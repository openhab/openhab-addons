#!/usr/bin/env python3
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
"""Self-contained Positec Cloud Mock (OAuth2 + REST API v2 + MQTT-over-WS) for openHAB testing.

Zero external dependencies — uses Python 3 standard library only.
"""

from __future__ import annotations

import argparse
import asyncio
import base64
import json
import logging
import secrets
import time
import urllib.parse
from typing import Any

from mower_fleet import VirtualMower, build_default_fleet
from mqtt_ws_broker import MqttWsBroker

logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s [%(levelname)s] %(name)s: %(message)s",
)
LOGGER = logging.getLogger("positec.http")

VALID_CLIENT_IDS = {
    "150da4d2-bb44-433b-9429-3773adc70a2a",  # Worx
    "013132A8-DB34-4101-B993-3C8348EA0EBC",  # Legacy Worx
    "931d4bc4-3192-405a-be78-98e43486dc59",  # Kress
    "dec998a9-066f-433b-987a-f5fc54d3af7c",  # Landxcape
}


def _b64url(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode("ascii")


class TokenStore:
    def __init__(self, ttl_seconds: int, expected_user: str | None, expected_pass: str | None) -> None:
        self.ttl_seconds = ttl_seconds
        self.expected_user = expected_user
        self.expected_pass = expected_pass
        self.access_tokens: dict[str, float] = {}
        self.refresh_tokens: set[str] = set()

    def issue(self, username: str) -> dict[str, Any]:
        now = int(time.time())
        header = _b64url(json.dumps({"alg": "RS256", "typ": "JWT"}).encode())
        payload = _b64url(
            json.dumps({"sub": username, "iat": now, "exp": now + self.ttl_seconds, "jti": secrets.token_hex(8)}).encode()
        )
        signature = _b64url(secrets.token_bytes(32))
        access_token = f"{header}.{payload}.{signature}"
        refresh_token = f"ref_{secrets.token_urlsafe(24)}"
        self.access_tokens[access_token] = time.time() + self.ttl_seconds
        self.refresh_tokens.add(refresh_token)
        return {
            "token_type": "Bearer",
            "expires_in": self.ttl_seconds,
            "access_token": access_token,
            "refresh_token": refresh_token,
        }

    def is_valid_access_token(self, token: str) -> bool:
        exp = self.access_tokens.get(token)
        return exp is not None and time.time() < exp

    def expire_all(self) -> int:
        count = len(self.access_tokens)
        self.access_tokens.clear()
        return count


class PositecMockServer:
    def __init__(
        self,
        host: str,
        http_port: int,
        mqtt_port: int,
        token_ttl: int,
        username: str | None,
        password: str | None,
        tick_seconds: float,
    ) -> None:
        self.host = host
        self.http_port = http_port
        self.mqtt_port = mqtt_port
        self.tick_seconds = tick_seconds
        self.tokens = TokenStore(token_ttl, username, password)
        mqtt_uri = f"ws://{host}:{mqtt_port}/mqtt"
        self.fleet: dict[str, VirtualMower] = build_default_fleet(mqtt_uri)
        self.broker = MqttWsBroker(self.tokens.is_valid_access_token, self._on_mqtt_publish)
        self._http_server: asyncio.AbstractServer | None = None
        self._tick_task: asyncio.Task[None] | None = None

    async def start(self) -> None:
        await self.broker.start(self.host, self.mqtt_port)
        self._http_server = await asyncio.start_server(self._handle_http, self.host, self.http_port)
        LOGGER.info("HTTP OAuth2 + REST API listening on http://%s:%d", self.host, self.http_port)
        LOGGER.info("Loaded virtual mowers: %s", ", ".join(self.fleet.keys()))
        if self.tick_seconds > 0:
            self._tick_task = asyncio.create_task(self._tick_loop())

    async def stop(self) -> None:
        if self._tick_task is not None:
            self._tick_task.cancel()
        if self._http_server is not None:
            self._http_server.close()
            await self._http_server.wait_closed()
        await self.broker.stop()

    async def _tick_loop(self) -> None:
        while True:
            await asyncio.sleep(self.tick_seconds)
            for mower in self.fleet.values():
                if mower.tick():
                    await self.broker.publish(mower.command_out, json.dumps(mower.payload))

    async def _on_mqtt_publish(self, topic: str, message: str) -> None:
        target = next((m for m in self.fleet.values() if m.command_in == topic), None)
        if target is None:
            LOGGER.warning("No virtual mower matched commandIn topic %s", topic)
            return
        try:
            cmd_data = json.loads(message)
            if not isinstance(cmd_data, dict):
                return
        except json.JSONDecodeError:
            LOGGER.warning("Ignoring invalid JSON MQTT command: %s", message)
            return

        updated_payload = target.apply_mqtt_command(cmd_data)
        out_json = json.dumps(updated_payload)
        LOGGER.info(
            "MQTT TX [%s] (id=%s, ls=%s)",
            target.command_out,
            updated_payload.get("cfg", {}).get("id"),
            updated_payload.get("dat", {}).get("ls"),
        )
        await self.broker.publish(target.command_out, out_json)

    async def _handle_http(self, reader: asyncio.StreamReader, writer: asyncio.StreamWriter) -> None:
        try:
            raw_head = await asyncio.wait_for(reader.readuntil(b"\r\n\r\n"), timeout=10.0)
        except Exception:
            writer.close()
            return

        lines = raw_head.decode("iso-8859-1", errors="replace").split("\r\n")
        parts = lines[0].split(" ")
        if len(parts) < 2:
            writer.close()
            return
        method, raw_path = parts[0].upper(), parts[1]
        parsed_url = urllib.parse.urlsplit(raw_path)
        path = parsed_url.path

        headers: dict[str, str] = {}
        for line in lines[1:]:
            if ":" in line:
                k, v = line.split(":", 1)
                headers[k.strip().lower()] = v.strip()

        content_length = int(headers.get("content-length", "0"))
        body_bytes = await reader.readexactly(content_length) if content_length > 0 else b""
        body_text = body_bytes.decode("utf-8", errors="replace")

        status, resp_obj = await self._route_http(method, path, headers, body_text)
        resp_bytes = json.dumps(resp_obj).encode("utf-8")
        reason = {200: "OK", 400: "Bad Request", 401: "Unauthorized", 404: "Not Found"}.get(status, "Error")
        http_resp = (
            f"HTTP/1.1 {status} {reason}\r\n"
            "Content-Type: application/json\r\n"
            f"Content-Length: {len(resp_bytes)}\r\n"
            "Connection: close\r\n\r\n"
        ).encode("ascii") + resp_bytes
        writer.write(http_resp)
        await writer.drain()
        writer.close()
        await writer.wait_closed()

    def _require_bearer(self, headers: dict[str, str]) -> bool:
        auth = headers.get("authorization", "")
        if not auth.lower().startswith("bearer "):
            return False
        token = auth[7:].strip()
        return self.tokens.is_valid_access_token(token)

    async def _route_http(
        self, method: str, path: str, headers: dict[str, str], body_text: str
    ) -> tuple[int, Any]:
        LOGGER.info("HTTP %s %s", method, path)

        # --- OAuth2 ---
        if method == "POST" and path == "/oauth/token":
            try:
                data = json.loads(body_text) if body_text else {}
            except json.JSONDecodeError:
                data = {k: v[0] for k, v in urllib.parse.parse_qs(body_text).items()}
            grant_type = data.get("grant_type")
            client_id = data.get("client_id", "")
            if client_id and client_id not in VALID_CLIENT_IDS:
                return 400, {"error": "invalid_client"}
            if grant_type == "password":
                user = data.get("username", "")
                pwd = data.get("password", "")
                if (self.tokens.expected_user and user != self.tokens.expected_user) or (
                    self.tokens.expected_pass and pwd != self.tokens.expected_pass
                ):
                    return 401, {"error": "invalid_credentials"}
                return 200, self.tokens.issue(user or "mock-user")
            if grant_type == "refresh_token":
                ref = data.get("refresh_token", "")
                if ref not in self.tokens.refresh_tokens:
                    return 401, {"error": "invalid_grant"}
                return 200, self.tokens.issue("mock-user")
            return 400, {"error": "unsupported_grant_type"}

        # --- Admin / Fault-Injection Endpoints (no auth required) ---
        if path.startswith("/_mock/"):
            return await self._handle_mock_admin(method, path)

        # --- Protected Positec REST API v2 ---
        if not self._require_bearer(headers):
            return 401, {"message": "Unauthorized"}

        if method == "GET" and path == "/api/v2/product-items":
            return 200, [m.item for m in self.fleet.values()]

        if method == "GET" and path == "/api/v2/products":
            return 200, [
                {"id": 70, "code": "WR147E", "default_name": "Landroid L", "meters": 1000, "model_year": 2020},
                {"id": 110, "code": "WR208E", "default_name": "Landroid Vision M", "meters": 800, "model_year": 2023},
                {"id": 210, "code": "KR172E", "default_name": "Kress Mission RTKn", "meters": 2000, "model_year": 2024},
            ]

        prefix = "/api/v2/product-items/"
        if path.startswith(prefix):
            rest = path[len(prefix) :].split("/")
            serial = rest[0]
            mower = self.fleet.get(serial)
            if mower is None:
                return 404, {"message": f"Unknown mower {serial}"}

            if len(rest) == 1:
                if method == "GET":
                    return 200, mower.item
                if method == "PUT":
                    updates = json.loads(body_text) if body_text else {}
                    return 200, mower.apply_rest_put(updates)

            if len(rest) == 2 and rest[1] == "firmware-upgrade":
                if method == "GET":
                    return 200, mower.firmware_upgrade
                if method == "POST":
                    mower.firmware_upgrade["has_ota_upgrade"] = False
                    mower.item["firmware_version"] = mower.firmware_upgrade["product"]["version"]
                    return 200, {"status": "queued"}

            if len(rest) == 4 and rest[1] == "counters" and rest[3] == "reset" and method == "POST":
                if rest[2] == "blade":
                    mower.reset_blade_counter()
                    return 200, {"status": "ok"}
                if rest[2] == "battery":
                    mower.reset_battery_counter()
                    return 200, {"status": "ok"}

        return 404, {"message": f"Not found: {path}"}

    async def _handle_mock_admin(self, method: str, path: str) -> tuple[int, Any]:
        parts = [p for p in path.split("/") if p]
        # /_mock/disconnect-mqtt
        if parts == ["_mock", "disconnect-mqtt"]:
            dropped = await self.broker.disconnect_all()
            return 200, {"disconnected_clients": dropped}
        # /_mock/expire-token
        if parts == ["_mock", "expire-token"]:
            cleared = self.tokens.expire_all()
            return 200, {"expired_tokens": cleared}
        # /_mock/{serial}/{action}/{value}
        if len(parts) == 4:
            _, serial, action, value = parts
            mower = self.fleet.get(serial)
            if mower is None:
                return 404, {"error": f"Unknown mower {serial}"}
            dat = mower.payload.setdefault("dat", {})
            if action == "error":
                dat["le"] = int(value)
                mower.touch_timestamp()
                await self.broker.publish(mower.command_out, json.dumps(mower.payload))
                return 200, {"serial": serial, "le": dat["le"]}
            if action == "status":
                dat["ls"] = int(value)
                mower.touch_timestamp()
                await self.broker.publish(mower.command_out, json.dumps(mower.payload))
                return 200, {"serial": serial, "ls": dat["ls"]}
            if action == "rain":
                raining = value.lower() in ("on", "true", "1")
                rain_delay = int(mower.payload.get("cfg", {}).get("rd", 120)) or 120
                cnt = rain_delay * 60 if mower.cloud == "kress" else rain_delay
                dat["rain"] = {"s": 1 if raining else 0, "cnt": cnt if raining else 0}
                mower.touch_timestamp()
                await self.broker.publish(mower.command_out, json.dumps(mower.payload))
                return 200, {"serial": serial, "rain": dat["rain"]}
            if action == "online":
                mower.item["online"] = value.lower() in ("true", "1", "on")
                return 200, {"serial": serial, "online": mower.item["online"]}
        return 404, {"error": f"Unknown admin endpoint: {path}"}


async def _run(args: argparse.Namespace) -> None:
    server = PositecMockServer(
        host=args.host,
        http_port=args.http_port,
        mqtt_port=args.mqtt_port,
        token_ttl=args.token_ttl,
        username=args.username,
        password=args.password,
        tick_seconds=args.tick,
    )
    await server.start()
    try:
        await asyncio.Event().wait()
    except (KeyboardInterrupt, asyncio.CancelledError):
        pass
    finally:
        await server.stop()


def main() -> None:
    parser = argparse.ArgumentParser(description="Local Positec Cloud Mock (OAuth2 + REST v2 + MQTT-over-WS)")
    parser.add_argument("--host", default="127.0.0.1", help="Bind host (default: 127.0.0.1)")
    parser.add_argument("--http-port", type=int, default=8088, help="HTTP OAuth2/REST port (default: 8088)")
    parser.add_argument("--mqtt-port", type=int, default=9001, help="MQTT-over-WS port (default: 9001)")
    parser.add_argument("--token-ttl", type=int, default=3600, help="OAuth2 access token TTL in seconds (default: 3600)")
    parser.add_argument("--username", default=None, help="Optional required login username (default: accept any)")
    parser.add_argument("--password", default=None, help="Optional required login password (default: accept any)")
    parser.add_argument("--tick", type=float, default=10.0, help="Simulation tick interval in seconds (0 disables)")
    args = parser.parse_args()
    try:
        asyncio.run(_run(args))
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
