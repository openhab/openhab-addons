# Pi-hole Binding

The Pi-hole Binding is a bridge between openHAB and Pi-hole, enabling users to integrate Pi-hole statistics and controls into their home automation setup. Pi-hole is a DNS-based ad blocker that can run on a variety of platforms, including Raspberry Pi.

Pi-hole is a powerful network-level advertisement and internet tracker blocking application.
By intercepting DNS requests, it can prevent unwanted content from being displayed on devices connected to your network.
The Pi-hole Binding allows you to monitor Pi-hole statistics and control its functionality directly from your openHAB setup.

## Features

- Real-time Statistics: Monitor key metrics such as the number of domains being blocked, DNS queries made today, and ads blocked today.
- Control: Enable or disable Pi-hole's blocking functionality, configure blocking options, and adjust privacy settings directly from openHAB.
- Integration: Seamlessly integrate Pi-hole data and controls with other openHAB items and rules to create advanced automation scenarios.
- Version 6 of piHole is supported (configured via the `serverVersion` configuration parameter) starting with version 6.3 (6.2 will not work).

## Supported Things

- `server`: Pi-hole server

## Thing Configuration

### `server` Thing Configuration

| Name                    | Type    | Description                                                            | Default | Required | Advanced |
| ----------------------- | ------- | ---------------------------------------------------------------------- | ------- | -------- | -------- |
| hostname                | text    | URL of the Pi-hole web server, e.g. `http://192.168.1.2`               | N/A     | yes      | no       |
| token                   | text    | Token to access the device (see below)                                 | N/A     | yes      | no       |
| serverVersion           | text    | API of the server: `v5` or `v6`                                        | v5      | no       | no       |
| refreshIntervalSeconds  | integer | Interval the device is polled in sec                                   | 600     | no       | yes      |
| noSessionRecheckSeconds | integer | Seconds before asking a v6 server without password for a session again | 300     | no       | yes      |

### Generating a token

The procedure for generating a token in version 5 is different from generating one in version 6:

- Version 5: Go to `settings` > `API` > `Show API token`
- Version 6: Go to `settings` > `Web Interface - API Settings` > `Expert` > `Configure app password` > Copy the `app password` > `Enable new app password`

## Channels

| Channel                 | Type                 | Read/Write | Description                                                |
| ----------------------- | -------------------- | ---------- | ---------------------------------------------------------- |
| domains-being-blocked   | Number               | RO         | The total number of domains currently being blocked.       |
| dns-queries-today       | Number               | RO         | The count of DNS queries made today.                       |
| ads-blocked-today       | Number               | RO         | The number of ads blocked today.                           |
| ads-percentage-today    | Number:Dimensionless | RO         | The percentage of ads blocked today.                       |
| unique-domains          | Number               | RO         | The count of unique domains queried.                       |
| queries-forwarded       | Number               | RO         | The number of queries forwarded to an external DNS server. |
| queries-cached          | Number               | RO         | The number of queries served from the cache.               |
| clients-ever-seen       | Number               | RO         | The total number of unique clients ever seen.              |
| unique-clients          | Number               | RO         | The current count of unique clients.                       |
| dns-queries-all-types   | Number               | RO         | The total number of DNS queries of all types.              |
| reply-unknown           | Number               | RO         | DNS replies with an unknown status.                        |
| reply-nodata            | Number               | RO         | DNS replies indicating no data.                            |
| reply-nxdomain          | Number               | RO         | DNS replies indicating non-existent domain.                |
| reply-cname             | Number               | RO         | DNS replies with a CNAME record.                           |
| reply-ip                | Number               | RO         | DNS replies with an IP address.                            |
| reply-domain            | Number               | RO         | DNS replies with a domain name.                            |
| reply-rrname            | Number               | RO         | DNS replies with a resource record name.                   |
| reply-servfail          | Number               | RO         | DNS replies indicating a server failure.                   |
| reply-refused           | Number               | RO         | DNS replies indicating refusal.                            |
| reply-notimp            | Number               | RO         | DNS replies indicating not implemented.                    |
| reply-other             | Number               | RO         | DNS replies with other statuses.                           |
| reply-dnssec            | Number               | RO         | DNS replies with DNSSEC information.                       |
| reply-none              | Number               | RO         | DNS replies with no data.                                  |
| reply-blob              | Number               | RO         | DNS replies with a BLOB (binary large object).             |
| dns-queries-all-replies | Number               | RO         | The total number of DNS queries with all reply types.      |
| privacy-level           | Number               | RO         | The privacy level setting.                                 |
| enabled                 | Switch               | RO         | The current status of blocking                             |
| disable-enable          | String               | RW         | Is blocking enabled/disabled                               |
| gravity-last-update     | DateTime             | RO         | Last update of gravity                                     |
| gravity-file-exists     | Switch               | RO         | Does gravity file exists                                   |

## Troubleshooting

When the Thing goes OFFLINE, its status text says what went wrong.

### No Pi-hole API found, or the connection is refused

Pi-hole v6 serves its web interface and API with its own web server (pihole-FTL), by default on port 80 (HTTP) and 443 (HTTPS).
Some installations use other ports, for example when another web server already uses port 80.
That can be a NAS web interface or a reverse proxy, but also the `lighttpd` web server left over from Pi-hole v5.
`hostname` then points to that other web server, or to a port where nothing listens.

Check which ports Pi-hole uses, on the Pi-hole machine:

```shell
sudo pihole-FTL --config webserver.port
```

The default answer is `80o,443os,[::]:80o,[::]:443os`; the [Pi-hole documentation](https://docs.pi-hole.net/ftldns/configfile/) explains the format (setting `webserver.port`).
Either add Pi-hole's HTTP port to `hostname` (for example `http://192.168.1.2:8080`), or move Pi-hole back to port 80 if nothing else needs it:

```shell
sudo pihole-FTL --config webserver.port '80o,443os,[::]:80o,[::]:443os'
```

### openHAB does not trust the HTTPS certificate

Pi-hole's HTTPS certificate is issued for the name `pi.hole` by a certificate authority that Pi-hole creates itself.
openHAB does not trust that authority, and the name does not match an IP address, so `https://` fails.
Use `http://`, or install a certificate that openHAB trusts for the name in `hostname`.

### Pi-hole rejected the token

Generate a new app password (v6) or copy the API token again (v5), see [Generating a token](#generating-a-token), and paste it into `token`.

## Full Example

### Thing Configuration

```java
Thing pihole:server:a4a077edb8 "Pi-hole" @ "Location"
[
    refreshIntervalSeconds=600,
    hostname="http://123.456.7.89",
    token="as654gadf3h1dsfh654dfh6fh7et654asd3g21fh654eth8t4swd4g3s1g65sfg5"
] {
    Channels:
        Type number : domains_being_blocked "Domains Blocked" [ ]
        Type number : dns_queries_today "DNS Queries Today" [ ]
        Type number : ads_blocked_today "Ads Blocked Today" [ ]
        Type Number:Dimensionless : ads_percentage_today "Ads Percentage Today" [ ]
        Type number : unique_domains "Unique Domains" [ ]
        Type number : queries_forwarded "Queries Forwarded" [ ]
        Type number : queries_cached "Queries Cached" [ ]
        Type number : clients_ever_seen "Clients Ever Seen" [ ]
        Type number : unique_clients "Unique Clients" [ ]
        Type number : dns_queries_all_types "DNS Queries (All Types)" [ ]
        Type number : reply_UNKNOWN "Reply UNKNOWN" [ ]
        Type number : reply_NODATA "Reply NODATA" [ ]
        Type number : reply_NXDOMAIN "Reply NXDOMAIN" [ ]
        Type number : reply_CNAME "Reply CNAME" [ ]
        Type number : reply_IP "Reply IP" [ ]
        Type number : reply_DOMAIN "Reply DOMAIN" [ ]
        Type number : reply_RRNAME "Reply RRNAME" [ ]
        Type number : reply_SERVFAIL "Reply SERVFAIL" [ ]
        Type number : reply_REFUSED "Reply REFUSED" [ ]
        Type number : reply_NOTIMP "Reply NOTIMP" [ ]
        Type number : reply_OTHER "Reply OTHER" [ ]
        Type number : reply_DNSSEC "Reply DNSSEC" [ ]
        Type number : reply_NONE "Reply NONE" [ ]
        Type number : reply_BLOB "Reply BLOB" [ ]
        Type number : dns_queries_all_replies "DNS Queries (All Replies)" [ ]
        Type number : privacy_level "Privacy Level" [ ]
        Type switch : enabled "Status" [ ]
        Type string : disable-enable "Disable Blocking" [ ]
}
```

### Item Configuration

```java
Number domains_being_blocked "Domains Blocked" { channel="pihole:server:a4a077edb8:domains_being_blocked" }
Number dns_queries_today "DNS Queries Today" { channel="pihole:server:a4a077edb8:dns_queries_today" }
Number ads_blocked_today "Ads Blocked Today" { channel="pihole:server:a4a077edb8:ads_blocked_today" }
Number:Dimensionless ads_percentage_today "Ads Percentage Today" { channel="pihole:server:a4a077edb8:ads_percentage_today" }
Number unique_domains "Unique Domains" { channel="pihole:server:a4a077edb8:unique_domains" }
Number queries_forwarded "Queries Forwarded" { channel="pihole:server:a4a077edb8:queries_forwarded" }
Number queries_cached "Queries Cached" { channel="pihole:server:a4a077edb8:queries_cached" }
Number clients_ever_seen "Clients Ever Seen" { channel="pihole:server:a4a077edb8:clients_ever_seen" }
Number unique_clients "Unique Clients" { channel="pihole:server:a4a077edb8:unique_clients" }
Number dns_queries_all_types "DNS Queries (All Types)" { channel="pihole:server:a4a077edb8:dns_queries_all_types" }
Number reply_UNKNOWN "Reply UNKNOWN" { channel="pihole:server:a4a077edb8:reply_UNKNOWN" }
Number reply_NODATA "Reply NODATA" { channel="pihole:server:a4a077edb8:reply_NODATA" }
Number reply_NXDOMAIN "Reply NXDOMAIN" { channel="pihole:server:a4a077edb8:reply_NXDOMAIN" }
Number reply_CNAME "Reply CNAME" { channel="pihole:server:a4a077edb8:reply_CNAME" }
Number reply_IP "Reply IP" { channel="pihole:server:a4a077edb8:reply_IP" }
Number reply_DOMAIN "Reply DOMAIN" { channel="pihole:server:a4a077edb8:reply_DOMAIN" }
Number reply_RRNAME "Reply RRNAME" { channel="pihole:server:a4a077edb8:reply_RRNAME" }
Number reply_SERVFAIL "Reply SERVFAIL" { channel="pihole:server:a4a077edb8:reply_SERVFAIL" }
Number reply_REFUSED "Reply REFUSED" { channel="pihole:server:a4a077edb8:reply_REFUSED" }
Number reply_NOTIMP "Reply NOTIMP" { channel="pihole:server:a4a077edb8:reply_NOTIMP" }
Number reply_OTHER "Reply OTHER" { channel="pihole:server:a4a077edb8:reply_OTHER" }
Number reply_DNSSEC "Reply DNSSEC" { channel="pihole:server:a4a077edb8:reply_DNSSEC" }
Number reply_NONE "Reply NONE" { channel="pihole:server:a4a077edb8:reply_NONE" }
Number reply_BLOB "Reply BLOB" { channel="pihole:server:a4a077edb8:reply_BLOB" }
Number dns_queries_all_replies "DNS Queries (All Replies)" { channel="pihole:server:a4a077edb8:dns_queries_all_replies" }
Number privacy_level "Privacy Level" { channel="pihole:server:a4a077edb8:privacy_level" }
Switch enabled "Status" { channel="pihole:server:a4a077edb8:enabled" }
String disable_enable "Disable Blocking" { channel="pihole:server:a4a077edb8:disable-enable" }
```

### Actions

The Pi-hole binding provides actions to use in rules:

```java
import java.util.concurrent.TimeUnit

rule "test"
when
    /* when */
then
    val actions = getActions("pihole", "pihole:server:as8af03m38")
    if (actions !== null) {
            // disable blocking for 5 * 60 seconds (5 minutes)
            actions.disableBlocking(5 * 60)

            // disable blocking for 5 minutes
            actions.disableBlocking(5, TimeUnit.MINUTES)

            // disable blocking for infinity
            actions.disableBlocking(0)
            actions.disableBlocking()

            // enable blocking
            actions.enableBlocking()
    }
end
```
