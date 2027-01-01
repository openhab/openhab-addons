#
# Copyright (c) 2010-2026 Contributors to the openHAB project
#
# See the NOTICE file(s) distributed with this work for additional
# information.
#
# This program and the accompanying materials are made available under the
# terms of the Eclipse Public License 2.0 which is available at
# http://www.eclipse.org/legal/epl-2.0
#
# SPDX-License-Identifier: EPL-2.0
#
"""Zero-dependency asyncio RFC 6455 WebSocket + MQTT 3.1.1 broker for Positec cloud mocking.

Validates Positec AWS IoT custom-authorizer JWT usernames on CONNECT:
  bot?jwt=<p0>.<p1>&x-amz-customauthorizer-name=''&x-amz-customauthorizer-signature=<p2>
"""

from __future__ import annotations

import asyncio
import base64
import hashlib
import logging
import struct
import urllib.parse
from collections.abc import Awaitable, Callable

LOGGER = logging.getLogger("positec.mqtt")

WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"

# MQTT 3.1.1 packet types
CONNECT = 1
CONNACK = 2
PUBLISH = 3
PUBACK = 4
SUBSCRIBE = 8
SUBACK = 9
UNSUBSCRIBE = 10
UNSUBACK = 11
PINGREQ = 12
PINGRESP = 13
DISCONNECT = 14


def _encode_remaining_length(length: int) -> bytes:
    out = bytearray()
    while True:
        byte = length % 128
        length //= 128
        if length > 0:
            byte |= 0x80
        out.append(byte)
        if length == 0:
            break
    return bytes(out)


def _decode_remaining_length(buf: bytes, offset: int) -> tuple[int, int] | None:
    multiplier = 1
    value = 0
    pos = offset
    while pos < len(buf):
        encoded = buf[pos]
        pos += 1
        value += (encoded & 0x7F) * multiplier
        if (encoded & 0x80) == 0:
            return value, pos
        multiplier *= 128
        if multiplier > 128 * 128 * 128:
            raise ValueError("Malformed MQTT remaining length")
    return None


def _read_utf8(buf: bytes, offset: int) -> tuple[str, int]:
    (length,) = struct.unpack_from("!H", buf, offset)
    start = offset + 2
    end = start + length
    return buf[start:end].decode("utf-8"), end


def _encode_utf8(text: str) -> bytes:
    raw = text.encode("utf-8")
    return struct.pack("!H", len(raw)) + raw


def extract_jwt_from_authorizer_username(username: str) -> str | None:
    """Reconstructs the original base64url JWT from Positec's MQTT custom-authorizer username."""
    if "?" not in username:
        return None
    _, query = username.split("?", 1)
    params = urllib.parse.parse_qs(query, keep_blank_values=True)
    jwt_part = params.get("jwt", [None])[0]
    sig_part = params.get("x-amz-customauthorizer-signature", [None])[0]
    if not jwt_part or not sig_part:
        return None
    combined = f"{jwt_part}.{sig_part}"
    # Reverse base64url->base64 transform performed by clients
    return combined.replace("/", "_").replace("+", "-")


class _WsMqttSession:
    def __init__(
        self,
        reader: asyncio.StreamReader,
        writer: asyncio.StreamWriter,
        broker: MqttWsBroker,
    ) -> None:
        self.reader = reader
        self.writer = writer
        self.broker = broker
        self.client_id = ""
        self.subscriptions: set[str] = set()
        self.closed = False
        self._packet_id = 1

    async def send_ws_frame(self, payload: bytes, opcode: int = 0x2) -> None:
        if self.closed:
            return
        header = bytearray([0x80 | opcode])
        length = len(payload)
        if length < 126:
            header.append(length)
        elif length < 65536:
            header.append(126)
            header.extend(struct.pack("!H", length))
        else:
            header.append(127)
            header.extend(struct.pack("!Q", length))
        self.writer.write(bytes(header) + payload)
        await self.writer.drain()

    async def read_ws_frame(self) -> tuple[int, bytes] | None:
        try:
            hdr = await self.reader.readexactly(2)
        except (asyncio.IncompleteReadError, ConnectionError):
            return None

        opcode = hdr[0] & 0x0F
        masked = (hdr[1] & 0x80) != 0
        length = hdr[1] & 0x7F
        if length == 126:
            (length,) = struct.unpack("!H", await self.reader.readexactly(2))
        elif length == 127:
            (length,) = struct.unpack("!Q", await self.reader.readexactly(8))

        mask_key = await self.reader.readexactly(4) if masked else b""
        data = await self.reader.readexactly(length)
        if masked:
            data = bytes(b ^ mask_key[i % 4] for i, b in enumerate(data))
        return opcode, data

    async def send_mqtt_publish(self, topic: str, payload: bytes, qos: int = 1) -> None:
        body = bytearray(_encode_utf8(topic))
        flags = (qos & 0x03) << 1
        if qos > 0:
            pid = self._packet_id
            self._packet_id = (self._packet_id % 65535) + 1
            body.extend(struct.pack("!H", pid))
        body.extend(payload)
        packet = bytes([(PUBLISH << 4) | flags]) + _encode_remaining_length(len(body)) + bytes(body)
        await self.send_ws_frame(packet)

    async def close(self) -> None:
        if self.closed:
            return
        self.closed = True
        try:
            self.writer.close()
            await self.writer.wait_closed()
        except Exception:
            pass


class MqttWsBroker:
    """Minimal MQTT 3.1.1 over WebSockets broker supporting Positec custom-authorizer auth."""

    def __init__(
        self,
        token_validator: Callable[[str], bool],
        on_publish: Callable[[str, str], Awaitable[None]],
    ) -> None:
        self._token_validator = token_validator
        self._on_publish = on_publish
        self._sessions: set[_WsMqttSession] = set()
        self._server: asyncio.AbstractServer | None = None

    async def start(self, host: str, port: int) -> None:
        self._server = await asyncio.start_server(self._handle_client, host, port)
        LOGGER.info("MQTT-over-WS broker listening on ws://%s:%d/mqtt", host, port)

    async def stop(self) -> None:
        await self.disconnect_all()
        if self._server is not None:
            self._server.close()
            await self._server.wait_closed()

    async def disconnect_all(self) -> int:
        sessions = list(self._sessions)
        for session in sessions:
            await session.close()
        self._sessions.clear()
        return len(sessions)

    async def publish(self, topic: str, payload: str) -> None:
        raw = payload.encode("utf-8")
        dead: list[_WsMqttSession] = []
        for session in list(self._sessions):
            if topic in session.subscriptions:
                try:
                    await session.send_mqtt_publish(topic, raw, qos=1)
                except Exception:
                    dead.append(session)
        for session in dead:
            self._sessions.discard(session)
            await session.close()

    async def _handle_client(self, reader: asyncio.StreamReader, writer: asyncio.StreamWriter) -> None:
        session = _WsMqttSession(reader, writer, self)
        try:
            if not await self._perform_ws_handshake(reader, writer):
                await session.close()
                return

            self._sessions.add(session)
            mqtt_buf = bytearray()

            while not session.closed:
                frame = await session.read_ws_frame()
                if frame is None:
                    break
                opcode, data = frame
                if opcode == 0x8:  # WS Close
                    await session.send_ws_frame(b"", opcode=0x8)
                    break
                if opcode == 0x9:  # WS Ping
                    await session.send_ws_frame(data, opcode=0xA)
                    continue
                if opcode in (0x1, 0x2, 0x0):
                    mqtt_buf.extend(data)
                    keep_going = await self._process_mqtt_buffer(session, mqtt_buf)
                    if not keep_going:
                        break
        except Exception as exc:
            LOGGER.debug("MQTT WS session error (%s): %s", session.client_id, exc)
        finally:
            self._sessions.discard(session)
            await session.close()
            LOGGER.info("MQTT client disconnected: %s", session.client_id or "<unidentified>")

    async def _perform_ws_handshake(self, reader: asyncio.StreamReader, writer: asyncio.StreamWriter) -> bool:
        try:
            raw_headers = await asyncio.wait_for(reader.readuntil(b"\r\n\r\n"), timeout=5.0)
        except Exception:
            return False

        lines = raw_headers.decode("iso-8859-1", errors="replace").split("\r\n")
        if not lines or "HTTP/" not in lines[0]:
            return False

        headers: dict[str, str] = {}
        for line in lines[1:]:
            if ":" in line:
                k, v = line.split(":", 1)
                headers[k.strip().lower()] = v.strip()

        ws_key = headers.get("sec-websocket-key")
        if not ws_key:
            writer.write(b"HTTP/1.1 400 Bad Request\r\n\r\n")
            await writer.drain()
            return False

        accept = base64.b64encode(hashlib.sha1((ws_key + WS_GUID).encode("ascii")).digest()).decode("ascii")
        proto_header = ""
        req_protos = headers.get("sec-websocket-protocol", "")
        if "mqtt" in [p.strip().lower() for p in req_protos.split(",") if p.strip()]:
            proto_header = "Sec-WebSocket-Protocol: mqtt\r\n"

        response = (
            "HTTP/1.1 101 Switching Protocols\r\n"
            "Upgrade: websocket\r\n"
            "Connection: Upgrade\r\n"
            f"Sec-WebSocket-Accept: {accept}\r\n"
            f"{proto_header}"
            "\r\n"
        )
        writer.write(response.encode("ascii"))
        await writer.drain()
        return True

    async def _process_mqtt_buffer(self, session: _WsMqttSession, buf: bytearray) -> bool:
        while len(buf) >= 2:
            decoded = _decode_remaining_length(buf, 1)
            if decoded is None:
                return True
            rem_len, body_start = decoded
            total_len = body_start + rem_len
            if len(buf) < total_len:
                return True

            first_byte = buf[0]
            packet_type = (first_byte >> 4) & 0x0F
            flags = first_byte & 0x0F
            body = bytes(buf[body_start:total_len])
            del buf[:total_len]

            if packet_type == CONNECT:
                if not await self._handle_connect(session, body):
                    return False
            elif packet_type == SUBSCRIBE:
                await self._handle_subscribe(session, body)
            elif packet_type == UNSUBSCRIBE:
                await self._handle_unsubscribe(session, body)
            elif packet_type == PUBLISH:
                await self._handle_publish(session, flags, body)
            elif packet_type == PUBACK:
                pass
            elif packet_type == PINGREQ:
                await session.send_ws_frame(bytes([PINGRESP << 4, 0]))
            elif packet_type == DISCONNECT:
                return False
        return True

    async def _handle_connect(self, session: _WsMqttSession, body: bytes) -> bool:
        _, pos = _read_utf8(body, 0)  # Protocol name ("MQTT")
        _proto_level = body[pos]
        connect_flags = body[pos + 1]
        pos += 4  # level(1) + flags(1) + keepalive(2)

        session.client_id, pos = _read_utf8(body, pos)
        has_will = bool(connect_flags & 0x04)
        has_username = bool(connect_flags & 0x80)
        has_password = bool(connect_flags & 0x40)

        if has_will:
            _, pos = _read_utf8(body, pos)
            _, pos = _read_utf8(body, pos)

        username = ""
        if has_username:
            username, pos = _read_utf8(body, pos)
        if has_password:
            _, pos = _read_utf8(body, pos)

        jwt_token = extract_jwt_from_authorizer_username(username)
        if not jwt_token or not self._token_validator(jwt_token):
            LOGGER.warning("MQTT CONNECT rejected (invalid/expired JWT) for client %s", session.client_id)
            await session.send_ws_frame(bytes([CONNACK << 4, 2, 0, 5]))  # 5 = Not Authorized
            return False

        LOGGER.info("MQTT client connected: %s", session.client_id)
        await session.send_ws_frame(bytes([CONNACK << 4, 2, 0, 0]))  # 0 = Accepted
        return True

    async def _handle_subscribe(self, session: _WsMqttSession, body: bytes) -> None:
        (packet_id,) = struct.unpack_from("!H", body, 0)
        pos = 2
        granted: list[int] = []
        while pos < len(body):
            topic, pos = _read_utf8(body, pos)
            qos = body[pos]
            pos += 1
            session.subscriptions.add(topic)
            granted.append(min(qos, 1))
            LOGGER.info("MQTT client %s subscribed to %s (qos=%d)", session.client_id, topic, qos)
        payload = struct.pack("!H", packet_id) + bytes(granted)
        packet = bytes([SUBACK << 4]) + _encode_remaining_length(len(payload)) + payload
        await session.send_ws_frame(packet)

    async def _handle_unsubscribe(self, session: _WsMqttSession, body: bytes) -> None:
        (packet_id,) = struct.unpack_from("!H", body, 0)
        pos = 2
        while pos < len(body):
            topic, pos = _read_utf8(body, pos)
            session.subscriptions.discard(topic)
            LOGGER.info("MQTT client %s unsubscribed from %s", session.client_id, topic)
        packet = bytes([UNSUBACK << 4, 2]) + struct.pack("!H", packet_id)
        await session.send_ws_frame(packet)

    async def _handle_publish(self, session: _WsMqttSession, flags: int, body: bytes) -> None:
        qos = (flags >> 1) & 0x03
        topic, pos = _read_utf8(body, 0)
        packet_id = None
        if qos > 0:
            (packet_id,) = struct.unpack_from("!H", body, pos)
            pos += 2
        message = body[pos:].decode("utf-8", errors="replace")
        if qos == 1 and packet_id is not None:
            await session.send_ws_frame(bytes([PUBACK << 4, 2]) + struct.pack("!H", packet_id))
        LOGGER.info("MQTT RX [%s]: %s", topic, message)
        await self._on_publish(topic, message)
