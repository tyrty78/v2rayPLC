# Installing the olcrtc server

Step-by-step guide for running the olcrtc server that the v2rayNG `olcrtc`
plugin (and the standalone client) connects to. The server and the client are
the same Go binary; only `mode:` differs.

Русская версия: [olcrtc-server-install.ru.md](olcrtc-server-install.ru.md).

Sources live in [`server-olcrtc/`](../server-olcrtc) in this repository.

---

## 1. What you need

| Item | Notes |
|------|-------|
| Linux VPS with a public IP | 1 vCPU / 512 MB is enough; the tunnel is CPU-light at 30 fps |
| Go 1.24+ on the build machine | `go version`; cross-compiling from Windows/macOS works |
| A call-service room | Telemost: create a meeting on the site and copy the room id from the join link (`https://telemost.yandex.ru/j/<room id>`) |
| A shared secret | 32 random bytes, hex encoded (64 characters) |

The room id and the secret must be **identical** on the server and on every
client. A wrong room id means the two sides never meet; a wrong secret means
the encrypted handshake fails and the tunnel never comes up.

```bash
# generate the shared secret
openssl rand -hex 32
```

## 2. Build the binary

On the build machine, inside `server-olcrtc/`:

```bash
# native Linux build
go build -trimpath -ldflags '-s -w' -o olcrtc ./cmd/olcrtc

# cross-compile for a Linux server from Windows/macOS
GOOS=linux GOARCH=amd64 go build -trimpath -ldflags '-s -w' -o olcrtc ./cmd/olcrtc
```

Copy the result to the server:

```bash
scp olcrtc root@SERVER:/usr/local/bin/olcrtc
ssh root@SERVER 'chmod +x /usr/local/bin/olcrtc'
```

## 3. Create the server config

```bash
install -d /usr/local/etc/olcrtc
```

`/usr/local/etc/olcrtc/server.yaml`:

```yaml
mode: srv                      # srv = this side is the server

auth:
  provider: telemost           # jitsi, telemost or wbstream

room:
  id: "1234567890"             # room id from the join link, same as the client

crypto:
  key: "REPLACE_WITH_64_HEX_CHARS"   # openssl rand -hex 32, same as the client
  # key_file: "/usr/local/etc/olcrtc/olcrtc.key"   # alternative to `key`

net:
  transport: vp8channel        # Telemost: vp8channel is the stable choice
  dns: "9.9.9.9:53"

liveness:
  interval: 10s
  timeout: 10s
  failures: 4

socks:
  proxy_addr: ""               # optional SOCKS5 the server sends traffic through
  proxy_port: 0

vp8:
  fps: 30
  batch_size: 64
  max_frame_size: 4096         # 4096 measured best on Telemost, see §8

debug: false
```

Protect the file:

```bash
chmod 600 /usr/local/etc/olcrtc/server.yaml
```

Instead of inlining the secret you can put the hex string in a file and use
`crypto.key_file: "/usr/local/etc/olcrtc/olcrtc.key"` (mode 600, no trailing
text). `crypto.key` and `crypto.key_file` are mutually exclusive.

## 4. Create the systemd service

`/etc/systemd/system/olcrtc.service`:

```ini
[Unit]
Description=OLC RTC tunnel server
After=network-online.target
Wants=network-online.target

[Service]
Type=simple
ExecStart=/usr/local/bin/olcrtc /usr/local/etc/olcrtc/server.yaml
Restart=always
RestartSec=5
LimitNOFILE=1048576
# the tunnel needs no privileges: run it as a dedicated user
DynamicUser=yes
StateDirectory=olcrtc
LogsDirectory=olcrtc

[Install]
WantedBy=multi-user.target
```

Load and start it:

```bash
systemctl daemon-reload
systemctl enable --now olcrtc
systemctl status olcrtc --no-pager
journalctl -u olcrtc -f          # live log
```

`Restart=always` matters: a call service may drop a participant, and the server
reconnects into the room on its own.

## 5. Network

Nothing has to be opened inbound: the tunnel is an outbound WebRTC session to
the call service (Telemost/Jitsi/WB Stream). Outbound UDP 443 and TCP 443 must
be allowed.

If the host sits behind a restrictive firewall and WebRTC cannot establish a
direct path, the provider's TURN servers carry the media; that also works
without inbound rules.

## 6. Connect a client

Client config (`mode: cnc`) with the same `room.id` and `crypto.key`:

```yaml
mode: cnc

auth:
  provider: telemost

room:
  id: "1234567890"

crypto:
  key: "REPLACE_WITH_64_HEX_CHARS"

net:
  transport: vp8channel
  dns: "9.9.9.9:53"

socks:
  host: "127.0.0.1"
  port: 8808

vp8:
  fps: 30
  batch_size: 64
  max_frame_size: 4096
```

Then point a client at the SOCKS5 listener:

```bash
curl --socks5-hostname 127.0.0.1:8808 https://ifconfig.me/ip
```

Acceptance signs on the server side:

```bash
journalctl -u olcrtc -n 100 | grep -E 'peer session created|traffic:'
```

* `peer session created epoch=0x...` - the peer was registered.
* `traffic: session=... addr=host:443 in=... out=...` - bytes actually moved.

## 7. Updating and troubleshooting

```bash
# update
scp olcrtc root@SERVER:/usr/local/bin/olcrtc.new
ssh root@SERVER 'mv /usr/local/bin/olcrtc.new /usr/local/bin/olcrtc && systemctl restart olcrtc'
```

| Symptom | Likely cause |
|---------|--------------|
| `config file not found` | wrong path in `ExecStart` |
| `crypto key` error | not 64 hex characters, or `key` and `key_file` both set |
| The server runs but no `peer session created` appears | the client uses another room id, secret or provider |
| `peer session created` appears but no `traffic:` line | the SFU is not forwarding yet: Telemost needs 30-75 s from joining; wait and retry |
| Tunnel up, speed a few KB/s | sample cap too small for the frame rate, see §8 |
| Tunnel dies after a minute of load | sample cap too large: the SFU drops whole frames above ~5 KB |

## 8. Tuning (measured on Telemost)

Throughput is roughly `fps * max_frame_size`; the SFU caps how large a single
sample may be.

| `max_frame_size` | `fps` | Measured download |
|:---:|:---:|:---:|
| 2048 | 30 | ~23 KB/s |
| 4096 | 30 | ~52 KB/s |
| 8192 and above | 30 | media path stalls, tunnel unusable |

`kcp_window` stays `0` (derived from `fps * max_frame_size`). A fixed large
window makes KCP resend segments that are still queued for the writer, which
collapses the tunnel to a few KB/s.

The ceiling of one track is the SFU's, not the code's: raising the frame rate
does not help (2048/60 is twice as slow as 2048/30, because the samples get
smaller while the per-sample overhead stays), and the SFU drops any sample above
~5 KB whole.

That budget is per track and per participant. Measured: two servers in two
different rooms, one client per room, simultaneous 1 MB downloads gave 21.7 and
22.2 KB/s, 43.9 KB/s in total against 23 KB/s for a single tunnel. Hence the
working recipe: several rooms plus balancing on the client. Parallel flows speed
up (browser, updates, several downloads); a single TCP connection stays on its
own tunnel's ceiling.

A second room is a second unit with the same key and a different `room.id`:

```sh
cp /usr/local/etc/olcrtc/server-tml.yaml /usr/local/etc/olcrtc/server-tml2.yaml
# change room.id in the new file to the second room
sed 's|server-tml.yaml|server-tml2.yaml|; s|OLC RTC Server|OLC RTC Server (room 2)|' \
  /etc/systemd/system/olcrtc.service > /etc/systemd/system/olcrtc-tml2.service
systemctl daemon-reload && systemctl enable --now olcrtc-tml2
```

Do not leave two units pointing at the same config: two processes in one room
publish the same track, and the client then fails to latch now and then
(`accepted=0`, `handshake: timeout`). Check that each room has exactly one
instance:

```sh
for p in $(pgrep -x olcrtc); do echo "$p $(cat /proc/$p/cgroup)"; done
```

On the client side both rooms go into **one** profile: the room field takes a
comma-separated list (`111, 222`) and the key stays shared. The app starts one
olcrtc client process per room and balances the traffic across them, so no
policy group is needed. A room that never joins does not fail the session: the
tunnel keeps running on the rooms that did. Starting the clients 3-5 s apart
still helps — joining both at once can leave one with `handshake: timeout` and a
reconnect loop.

## 9. Running several clients

One server serves many clients in the same room; each client is tracked by its
own epoch and its own KCP session. Keep the room private or at least
unpredictable: anyone who joins the room and knows the secret can use the
tunnel.
