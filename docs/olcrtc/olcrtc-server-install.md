# Installing the v2rayPLC OlcRTC server on Linux

**English** / [Русский](olcrtc-server-install.ru.md)

This is a complete guide to installing the server side of OlcRTC from the
v2rayPLC fork on a Linux VPS. The server accepts clients using the `olcrtc`
transport and carries their traffic out to the Internet.

The server and client are the same Go program. Only `mode:` differs: `srv` for
the server, `cnc` for a client. The server sources are in
[`server-olcrtc/`](../../server-olcrtc) in this repository. They are an upstream
olcrtc tree with the fork's local changes described in
[`VENDORED.md`](../../server-olcrtc/VENDORED.md) and summarized in section 10.

The APKs in the GitHub releases are Android client files. There is no prebuilt
Linux server binary in the releases; build it from source with the commands
below. No Android SDK, NDK or git submodules are needed for the server build.

The examples use Debian/Ubuntu commands (`apt-get`, `ufw`) and systemd. On
Fedora/RHEL replace the package commands with `dnf` and, if needed, the nologin
path in the `useradd` command. The binary and systemd steps are the same.

## 1. How it works

```text
v2rayPLC / standalone olcrtc client
              |
              v
       WebRTC call service (Telemost, Jitsi, WB Stream)
              |
              v
       olcrtc server (mode: srv)  --->  Internet
```

- The client joins a call room in `mode: cnc`. The server joins the same room in
  `mode: srv`. The call service's SFU forwards the media between them.
- OlcRTC carries its encrypted tunnel inside that media. Neither side accepts
  direct connections from the other side over an inbound TCP port.
- The server exits traffic to the Internet from the VPS (or from the optional
  SOCKS5 proxy configured in `socks.proxy_*`). The client's local SOCKS listener
  exists only in `mode: cnc`.
- Both sides must use the same `auth.provider`, `room.id`, `crypto` key and
  `net.transport`. A different key fails the encrypted handshake; a different
  room means the peers never meet.
- You do not need a domain name, a TLS certificate, a reverse proxy or an
  inbound port. You do need outbound WebRTC connectivity to the call provider.

## 2. Requirements

| Item | What you need |
|------|---------------|
| Linux host | 64-bit x86_64 or arm64 VPS with systemd and sudo/root access, about 1 vCPU / 512 MB RAM. The tunnel is light at 30 fps; allow roughly 1 GB of free disk while building with Go. |
| Network | Outbound TCP and UDP to the call provider and its TURN/STUN servers, plus DNS. A public IP is recommended, but NAT with STUN/TURN can work. No fixed inbound port is required. |
| Go | Go 1.26.3 or newer if you build on the VPS (the exact lower bound is the `go` directive in [`go.mod`](../../server-olcrtc/go.mod)). The example below uses 1.26.5. Cross-compiling from another machine also needs Go 1.26.3+. |
| Call account and room | A room in Telemost, Jitsi or WB Stream. No extra OlcRTC account is needed. |
| Shared secret | 32 random bytes written as 64 hex characters. Both the server and every client need the same value. |
| Client | The v2rayPLC Android app with `plugin-olcrtc`, or a standalone `olcrtc` client built from the same source. |

Provider and transport choices:

| Provider | `auth.provider` | `net.transport` | `room.id` |
|----------|-----------------|-----------------|-----------|
| Telemost | `telemost` | `vp8channel` | Room id from the join link. For `https://telemost.yandex.ru/j/1234567890` use `1234567890`, not the whole URL. |
| Jitsi | `jitsi` | `datachannel` | Room URL or room name, e.g. `https://meet.jit.si/olcrtc-example`. A self-hosted Jitsi URL also works if it is reachable from the VPS. |
| WB Stream | `wbstream` | `vp8channel` | Room id from a room created at `https://stream.wb.ru`. |

For Telemost, use `vp8channel`: Telemost no longer forwards the DataChannel
transport reliably. WB Stream's DataChannel needs a moderator account token;
the guest flow works with `vp8channel`. The rest of this guide's main example
uses Telemost + `vp8channel`, because that is the combination used with
v2rayPLC's multi-room profiles.

## 3. Prepare the Linux host

Run these commands as a user with sudo. They install the tools needed to fetch,
build and secure the server.

```bash
sudo apt-get update
sudo apt-get install -y ca-certificates curl git openssl
```

Create a dedicated system user for the service. It needs no shell and does not
run as root. The command is safe to repeat: if the user already exists, the
first part succeeds and `useradd` is skipped.

```bash
id olcrtc >/dev/null 2>&1 || \
  sudo useradd --system --user-group \
    --home-dir /var/lib/olcrtc --create-home \
    --shell /usr/sbin/nologin olcrtc
```

Create the configuration directory (readable only by root and the `olcrtc`
group) and the service's home/state directory:

```bash
sudo install -d -o root -g olcrtc -m 0750 /etc/olcrtc
sudo install -d -o olcrtc -g olcrtc -m 0750 /var/lib/olcrtc
```

Check the account:

```bash
getent passwd olcrtc
getent group olcrtc
```

## 4. Build and install the server binary

### 4.1 Build on the VPS

First check whether Go is already installed:

```bash
go version
```

If it reports Go 1.26.3 or newer, skip installing Go. Otherwise install the
official toolchain. Replace `linux-amd64` with `linux-arm64` on an arm64 VPS
(`uname -m` prints `aarch64` there). The version in the example may be replaced
with a newer 1.26.x release from <https://go.dev/dl/>.

```bash
cd /tmp
GO_VERSION=1.26.5
curl -fsSLO "https://go.dev/dl/go${GO_VERSION}.linux-amd64.tar.gz"
sudo rm -rf /usr/local/go
sudo tar -C /usr/local -xzf "go${GO_VERSION}.linux-amd64.tar.gz"
printf 'export PATH=/usr/local/go/bin:$PATH\n' | \
  sudo tee /etc/profile.d/go.sh >/dev/null
export PATH=/usr/local/go/bin:$PATH
go version
```

Clone the fork and build only the server command. `CGO_ENABLED=0` produces a
static binary, the same way the project's own cross-build does; the server uses
no cgo.

```bash
cd ~
git clone --depth 1 https://github.com/tyrty78/v2rayPLC.git
cd v2rayPLC/server-olcrtc
go mod download
CGO_ENABLED=0 go build -trimpath -ldflags '-s -w' \
  -o /tmp/olcrtc ./cmd/olcrtc
sudo install -o root -g root -m 0755 /tmp/olcrtc /usr/local/bin/olcrtc
ls -l /usr/local/bin/olcrtc
```

If the repository is already cloned, skip `git clone` and go directly to the
existing `v2rayPLC/server-olcrtc`. The first build can take a few minutes while
Go downloads modules.

To record which commit this copy was built from, note the current commit:

```bash
git -C ~/v2rayPLC rev-parse --short HEAD
```

The command prints the commit the binary was built from.

### 4.2 Or cross-compile on another machine

The server can be built on Windows, macOS or another Linux machine and copied
to the VPS. On Windows use WSL or Git Bash so the shell quoting is the same as
below.

```bash
cd v2rayPLC/server-olcrtc
CGO_ENABLED=0 GOOS=linux GOARCH=amd64 \
  go build -trimpath -ldflags '-s -w' -o olcrtc-linux-amd64 ./cmd/olcrtc

scp olcrtc-linux-amd64 root@SERVER_IP:/tmp/olcrtc
ssh root@SERVER_IP 'install -o root -g root -m 0755 /tmp/olcrtc /usr/local/bin/olcrtc'
```

For an arm64 VPS use `GOARCH=arm64` and a matching file suffix. Create the
`olcrtc` user and `/etc/olcrtc` as in section 3 on the VPS.

## 5. Create the shared secret and server config

### 5.1 Shared secret

Generate one 64-character hex key on the server. Do not reuse a password or an
old key from another service.

```bash
sudo sh -c 'umask 027; openssl rand -hex 32 > /etc/olcrtc/olcrtc.key'
sudo chown root:olcrtc /etc/olcrtc/olcrtc.key
sudo chmod 0640 /etc/olcrtc/olcrtc.key
sudo awk '{print length($0)}' /etc/olcrtc/olcrtc.key
```

The last command must print `64`. The key file has a newline at the end; the
program trims it, so the value is still 64 hex characters. Copy exactly that
value into every client profile, over a secure channel. Anyone who knows the
room id and this key can use the tunnel.

### 5.2 Telemost + vp8channel server config

Create `/etc/olcrtc/server.yaml`:

```bash
sudo tee /etc/olcrtc/server.yaml >/dev/null <<'YAML'
mode: srv

auth:
  provider: telemost

room:
  id: "1234567890"

crypto:
  # Relative to this YAML file: /etc/olcrtc/olcrtc.key
  key_file: "olcrtc.key"

net:
  transport: vp8channel
  dns: "9.9.9.9:53"

# Optional: send the server's outgoing traffic through a SOCKS5 proxy.
# socks:
#   proxy_addr: "127.0.0.1"
#   proxy_port: 1080
#   proxy_user: "user"
#   proxy_pass: "password"

vp8:
  fps: 30
  batch_size: 64
  max_frame_size: 4096     # cap for samples sent by the server (server -> client)
  kcp_window: 0            # 0 = derive the window from fps * max_frame_size

debug: false
YAML
```

Then replace the placeholder room id with the id from your Telemost join link:

```bash
sudoedit /etc/olcrtc/server.yaml
```

`room.id` is only the id for Telemost. Do not paste the full
`https://telemost.yandex.ru/j/...` URL into the field. Any client that should
use this server must have the same provider, room id, key and transport.

Instead of `key_file`, you can put the key directly in the YAML. The two ways
are mutually exclusive:

```yaml
crypto:
  key: "PASTE_THE_64_HEX_CHARACTERS_HERE"
```

### 5.3 A Jitsi config

For Jitsi the room field is the full room URL. `datachannel` needs no `vp8`
section:

```bash
sudo tee /etc/olcrtc/server.yaml >/dev/null <<'YAML'
mode: srv

auth:
  provider: jitsi

room:
  id: "https://meet.jit.si/olcrtc-example"

crypto:
  key_file: "olcrtc.key"

net:
  transport: datachannel
  dns: "9.9.9.9:53"

debug: false
YAML
```

For WB Stream use `auth.provider: wbstream`, `net.transport: vp8channel` and a
room id from `https://stream.wb.ru`. To try `datachannel` with WB Stream you
need a moderator/account token in `auth.token` on both sides; it does not work
in the normal guest flow.

More ready configurations for every provider/transport pair are in
[`server-olcrtc/docs/examples/server/`](../../server-olcrtc/docs/examples/server/).

### 5.4 File permissions

The service runs as user `olcrtc`, not as root. It must be able to read the
config and the key, but other local users must not.

```bash
sudo chown root:olcrtc /etc/olcrtc/server.yaml
sudo chmod 0640 /etc/olcrtc/server.yaml
sudo -u olcrtc test -r /etc/olcrtc/server.yaml && echo 'server.yaml is readable'
sudo -u olcrtc test -r /etc/olcrtc/olcrtc.key && echo 'olcrtc.key is readable'
```

Do not use `chmod 600 root:root` for these files if the service runs as
`olcrtc`; it would then be unable to read them.

The YAML parser is strict. A misspelled key or a field that this fork does not
support makes the program exit with a parse error instead of silently ignoring
it. Keep to the field names shown in this guide.

## 6. Create and start the systemd service

Create `/etc/systemd/system/olcrtc.service`:

```bash
sudo tee /etc/systemd/system/olcrtc.service >/dev/null <<'UNIT'
[Unit]
Description=v2rayPLC OlcRTC server
Wants=network-online.target
After=network-online.target

[Service]
Type=simple
User=olcrtc
Group=olcrtc
WorkingDirectory=/var/lib/olcrtc
ExecStart=/usr/local/bin/olcrtc /etc/olcrtc/server.yaml
Restart=always
RestartSec=5
LimitNOFILE=1048576
StateDirectory=olcrtc
NoNewPrivileges=true
PrivateTmp=true
ProtectSystem=full
ProtectHome=true

[Install]
WantedBy=multi-user.target
UNIT
```

Load the unit and start it:

```bash
sudo systemctl daemon-reload
sudo systemctl enable --now olcrtc
systemctl status olcrtc --no-pager
```

Check that it is active and look at the startup log:

```bash
systemctl is-active olcrtc
systemctl is-enabled olcrtc
sudo journalctl -u olcrtc -n 100 --no-pager
```

`Restart=always` is intentional: a call service can drop a participant, and the
server has to rejoin the room automatically. If the service is not running,
the journal shows the configuration or permission error.

After a client connects, the strongest success signs are lines such as:

```text
server: peer control session created peerID=...
peer session <id> opened (peer=... device=...)
peer connected: device=... session=...
traffic: session=... addr=host:443 in=... out=...
```

To filter them:

```bash
sudo journalctl -u olcrtc -n 500 --no-pager | \
  grep -E 'peer session|peer control session|peer connected|traffic:'
```

`peer connected` means the handshake completed. `traffic:` lines mean bytes
are actually moving. No `traffic:` line appears until a client sends something
through the tunnel.

For a live view:

```bash
sudo journalctl -u olcrtc -f
```

## 7. Network and firewall

No fixed inbound port has to be opened for the server. Do not open a SOCKS port
on the server: `socks.host` and `socks.port` are for client mode only. The
OlcRTC server joins the call service over outgoing WebRTC connections; the SFU
forwards media to it.

Allow outbound traffic. At minimum, the server needs:

- DNS to the resolver in `net.dns` (UDP/TCP 53, or the resolver's configured
  port);
- TCP 443 and UDP 443 for call-service signaling, WebRTC and TURN fallbacks;
- HTTPS/WebRTC access to the provider and to its STUN/TURN servers. If the
  provider uses other UDP ports, allow outbound UDP as well.

The simplest working policy is "allow all outbound, deny inbound, except SSH for
administration". With UFW, check the current state first. If UFW is not yet
enabled and you manage the host over SSH, allow SSH before enabling it. If UFW
is not installed yet and you want to use it, install it first with
`sudo apt-get install -y ufw`.

```bash
sudo ufw status verbose
sudo ufw allow OpenSSH
sudo ufw default deny incoming
sudo ufw default allow outgoing
sudo ufw enable
sudo ufw status verbose
```

If a cloud firewall or security group sits in front of the VPS, it too should
allow outbound traffic. No inbound HTTP, TCP or UDP rule is needed for OlcRTC.

Check that the provider name resolves from the VPS:

```bash
getent hosts telemost.yandex.ru
```

For Jitsi replace the host with the Jitsi instance in `room.id`. If DNS fails,
fix the resolver or the outbound DNS rule first.

## 8. Connect a client and verify the server

### 8.1 v2rayPLC Android app

1. Install the v2rayPLC app APK and `plugin-olcrtc` for the device ABI.
2. Create an OLCRTC profile. Fill in the editor's fields:
   - **Carrier (auth provider):** `Telemost`
   - **Transport:** `vp8channel`
   - **Room ID / URL (comma-separated):** `1234567890`
   - **Encryption key (64 hex):** the 64 characters from `/etc/olcrtc/olcrtc.key`
   - **DNS server (host:port):** `9.9.9.9:53`
   - **VP8 FPS:** `30`
   - **VP8 batch size:** `64`
3. Save and connect. The app will put up its VPN request; accept it.
4. Allow time for the first join. Telemost can take 30-75 seconds from the
   server joining the room until the SFU forwards the first useful media. Do
   not restart the service in a tight loop during that time.

Check the server journal as shown in section 6. Once the app sends traffic,
`peer connected` and `traffic:` lines should appear.

### 8.2 Standalone client check

The same Go program can be used as a client on any machine. This is useful for
proving that the server's egress works independently of the Android app. Build
a binary for that machine from the same `server-olcrtc` module, copy the shared
key to a client-side file with the same contents, and create a client config
next to it:

```yaml
mode: cnc

auth:
  provider: telemost

room:
  id: "1234567890"

crypto:
  key_file: "olcrtc.key"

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

debug: false
```

Run it and test through its SOCKS5 listener:

```bash
./olcrtc client.yaml
```

In another terminal:

```bash
curl --socks5-hostname 127.0.0.1:8808 https://ifconfig.me/ip
```

With no upstream proxy configured on the server, the returned address must be
the VPS's public egress IP. If `socks.proxy_*` is set on the server, it is the
proxy's egress IP. The Android app and `curl` generate traffic only when you
use the tunnel, so an otherwise idle client can show `peer connected` without
any `traffic:` lines.

Use a different machine for this test if possible. A client running on the VPS
itself also shows the VPS address when it exits, which does not prove the
remote path.

The Android app currently does not expose `vp8.max_frame_size` or
`vp8.kcp_window` in the profile editor; it sends only FPS and batch size. The
server's `max_frame_size` controls the server-to-client direction. See section
10 before tuning those values.

## 9. Running several rooms

One server process serves one room. To offer four Telemost rooms, run one
`olcrtc` process per room, each with its own YAML file and the same key. Use a
systemd template for the additional rooms; the main `olcrtc.service` continues
to serve room 1 from `server.yaml`.

Create the template unit:

```bash
sudo tee /etc/systemd/system/olcrtc@.service >/dev/null <<'UNIT'
[Unit]
Description=v2rayPLC OlcRTC server (room %i)
Wants=network-online.target
After=network-online.target

[Service]
Type=simple
User=olcrtc
Group=olcrtc
WorkingDirectory=/var/lib/olcrtc
ExecStart=/usr/local/bin/olcrtc /etc/olcrtc/%i.yaml
Restart=always
RestartSec=5
LimitNOFILE=1048576
StateDirectory=olcrtc
NoNewPrivileges=true
PrivateTmp=true
ProtectSystem=full
ProtectHome=true

[Install]
WantedBy=multi-user.target
UNIT
```

Create three more configs by copying the first one. The instance name is the
file stem: `olcrtc@room2` reads `/etc/olcrtc/room2.yaml`.

```bash
sudo systemctl daemon-reload
sudo install -o root -g olcrtc -m 0640 /etc/olcrtc/server.yaml /etc/olcrtc/room2.yaml
sudo install -o root -g olcrtc -m 0640 /etc/olcrtc/server.yaml /etc/olcrtc/room3.yaml
sudo install -o root -g olcrtc -m 0640 /etc/olcrtc/server.yaml /etc/olcrtc/room4.yaml
sudoedit /etc/olcrtc/room2.yaml
sudoedit /etc/olcrtc/room3.yaml
sudoedit /etc/olcrtc/room4.yaml
```

In each file replace `room.id` with that room's id. Leave the provider,
transport and `key_file` unchanged so all rooms use the same key. Then start
the three extra instances and verify that four servers are running:

```bash
sudo systemctl enable --now olcrtc@room2 olcrtc@room3 olcrtc@room4
systemctl list-units 'olcrtc*' --type=service --all --no-pager
pgrep -a olcrtc
```

Logs are per instance:

```bash
sudo journalctl -u olcrtc@room2 -f
```

In the v2rayPLC Android app, put the four room ids in one OLCRTC profile as a
comma-separated list in the room field:

```text
1111111111, 2222222222, 3333333333, 4444444444
```

The key is the same for all four. The app starts a client process per room and
balances flows across them. For standalone clients, run one client config per
room with a different `socks.port` for each; starting those client processes
3-5 seconds apart avoids simultaneous handshake warm-up races.

Never enable two server processes for the same room id with the same config:
two participants publishing the same track in one room makes the client's
handshake unstable. The main `olcrtc.service` already uses `server.yaml`; do not
also enable `olcrtc@server` or start another copy of that file.

Several clients can share one room and one server process: each client gets its
own session. Extra room processes are for extra tracks and aggregate
bandwidth, not for one client per process.

## 10. Fork-specific server behavior and tuning

The `server-olcrtc` tree used here is not stock upstream olcrtc. Its local
changes, listed in [`VENDORED.md`](../../server-olcrtc/VENDORED.md), include:

- **Longer cold-start windows.** For `vp8channel`, the client handshake window
  is 180 seconds and the control-stream liveness timeout is raised to 120
  seconds when the configured timeout is at or below the 15-second default. The
  server's peer-handshake budget is 16 x 15 = 240 seconds. This covers
  Telemost's 30-75 second SFU warm-up. A conventional transport such as
  DataChannel keeps a 15-second liveness timeout; its handshake window is 120
  seconds.
- **Configurable VP8 sample and KCP limits.** `vp8.max_frame_size` sets the
  largest sample a sender emits (1442..32768 bytes, default 2048).
  `vp8.kcp_window` overrides the bulk KCP send window in segments
  (32..4096, or `0` to derive it from `fps * max_frame_size`). With the former
  fixed 4096-segment window, KCP resent data still queued for the writer and
  the same 2048/30 stream ran at about 2 KB/s instead of about 23 KB/s.
- **Embedded name dictionaries.** If `data:` points to an existing directory
  without the optional `names`/`surnames` files, the server keeps the built-in
  dictionaries instead of failing startup.

Measured on Telemost for a single tunnel:

| `vp8.max_frame_size` | `vp8.fps` | Server-to-client throughput |
|:---:|:---:|:---:|
| 2048 | 30 | about 23 KB/s |
| 4096 | 30 | about 52 KB/s |
| 8192 and above | 30 | the media path stalls; the tunnel is unusable |

Recommended server settings, already used in section 5.2:

```yaml
vp8:
  fps: 30
  batch_size: 64
  max_frame_size: 4096
  kcp_window: 0
```

Keep `kcp_window: 0` unless you are testing a path with a very different RTT.
Set `max_frame_size` above 4096 only for experiments: the SFU drops samples
larger than about 5 KB whole. The limit is per sender, not a value both ends
must match. The v2rayPLC Android profile currently exposes only FPS and batch
size, so on the phone the upload direction uses the client-side defaults. Use
the standalone client config in section 8.2 if you need to set
`max_frame_size` on the client side too.

The SFU's budget is per track and per participant. Two servers in two rooms
with one client each measured 21.7 and 22.2 KB/s simultaneously (43.9 KB/s
total), against 23 KB/s for one tunnel. Parallel flows therefore benefit from
multiple rooms, while a single TCP connection stays close to its tunnel's
ceiling. The client-side balancing for a comma-separated room list is what
turns the separate server processes into one profile.

You normally do not need a `liveness:` block in the server YAML. If you do set
`liveness.timeout`, the fork's behavior above still applies: a value at or
below 15 seconds is raised to 120 seconds for `vp8channel`, and a larger value
is honored. Leave `debug: false` in production and enable it only while
collecting diagnostics.

## 11. Updating and rolling back

Keep the working copy of the repository on the VPS so updates are a pull and a
rebuild. Back up the current binary before replacing it.

```bash
cd ~/v2rayPLC
git pull --ff-only
cd server-olcrtc
go version                         # must satisfy the go directive in go.mod
CGO_ENABLED=0 go build -trimpath -ldflags '-s -w' \
  -o /tmp/olcrtc.new ./cmd/olcrtc

sudo cp -a /usr/local/bin/olcrtc /usr/local/bin/olcrtc.prev
sudo install -o root -g root -m 0755 /tmp/olcrtc.new /usr/local/bin/olcrtc.new
sudo mv /usr/local/bin/olcrtc.new /usr/local/bin/olcrtc
sudo systemctl restart olcrtc
```

If you enabled additional template instances, restart them too:

```bash
sudo systemctl restart olcrtc@room2 olcrtc@room3 olcrtc@room4
```

Then check the units and logs again:

```bash
systemctl is-active olcrtc
sudo journalctl -u olcrtc -n 100 --no-pager
```

Config files are not touched by an update. If a new release changes the config
schema or the minimum Go version, read the repository release notes before
restarting.

To roll back only the binary:

```bash
sudo install -o root -g root -m 0755 /usr/local/bin/olcrtc.prev /usr/local/bin/olcrtc
sudo systemctl restart olcrtc
```

And restart any `olcrtc@roomN` instances as well if you use them. Because
`server-olcrtc` is built from the same repository, a rollback binary is simply
a previously built copy from an earlier commit.

## 12. Troubleshooting

Start with the two most useful commands:

```bash
sudo systemctl status olcrtc --no-pager -l
sudo journalctl -u olcrtc -n 200 --no-pager
```

| Symptom | Likely cause | Check or fix |
|---------|--------------|--------------|
| Service fails at startup | Config parse, validation or permission error | Read the journal line. `config file not found` means the path in `ExecStart` is wrong. A `parse config` error points at the bad YAML field. |
| `permission denied` opening the config or key | File or directory not readable by `olcrtc` | Files should be `root:olcrtc` mode `0640`; `/etc/olcrtc` should be `root:olcrtc` mode `0750`. Test with `sudo -u olcrtc test -r ...`. |
| `field ... not found` or `cannot unmarshal` | Typo or unsupported YAML key | The parser is strict. Compare the file with section 5; do not invent a field. |
| `crypto.key and crypto.key_file cannot both be set` | Both forms of the key are present | Leave exactly one. Remove the `key:` line or the `key_file:` line. |
| `crypto key file is empty` or invalid key | Empty/malformed file or key not 64 hex characters | Regenerate with `openssl rand -hex 32`; check the value length with `awk` as in section 5.1. |
| Service is active, but no peer logs appear | Client uses another provider, room, key or transport; or has not connected yet | Match all four values. Check the client's connection error, then the server journal. |
| Client reports `handshake: timeout` | Telemost warm-up still in progress, or two server instances share one room | Wait 30-75 seconds for the first join. Ensure only one server process/config serves the room; stop a duplicate `olcrtc.service` or `olcrtc@...` instance. |
| `peer connected` appears, but no `traffic:` lines | Client is connected but idle, or its apps are not using the tunnel | Open a page or run the `curl` test from section 8.2 on the client. `traffic:` appears only when bytes move. |
| Low throughput | Per-track SFU ceiling or ineffective vp8 settings | Use section 10: `max_frame_size: 4096`, `fps: 30`, `kcp_window: 0`. Multiple rooms help parallel flows; one TCP stream is capped by its track. |
| Failures resolving destinations | `net.dns` unreachable from the VPS | Try a reachable resolver such as `9.9.9.9:53` or `1.1.1.1:53`; allow outbound DNS. |
| Some time after start the session reconnects | Provider removed the participant or the network path dropped | This is expected for a WebRTC call; `Restart=always` and the shorter `RestartSec` bring the service back. Persistent reconnects need the provider/network logs. |

For a foreground run with direct log output, stop the service first so there is
only one process in the room, then run the command as the service user:

```bash
sudo systemctl stop olcrtc
sudo -u olcrtc /usr/local/bin/olcrtc /etc/olcrtc/server.yaml
```

Press Ctrl+C to stop it, then bring the unit back:

```bash
sudo systemctl start olcrtc
```

To make a diagnostic run more verbose, set `debug: true` in
`/etc/olcrtc/server.yaml`, restart the unit, collect the journal, and return it
to `false` afterward.

Check for duplicate processes with:

```bash
pgrep -a olcrtc
```

## 13. Removing the server

Back up the key first if any remaining clients might still need it. Then
disable and remove the units, binary, config and system user. If you enabled
template instances, disable those too.

```bash
sudo systemctl disable --now olcrtc
# If used:
# sudo systemctl disable --now olcrtc@room2 olcrtc@room3 olcrtc@room4

sudo rm -f /etc/systemd/system/olcrtc.service
sudo rm -f /etc/systemd/system/olcrtc@.service
sudo systemctl daemon-reload

sudo rm -f /usr/local/bin/olcrtc
sudo rm -rf /etc/olcrtc /var/lib/olcrtc
sudo userdel olcrtc
```

If Go was installed only for this build, `/usr/local/go` and
`/etc/profile.d/go.sh` can also be removed. They are not needed by the running
server.

## 14. Security notes

- Treat the room id plus the 64-hex key as the access credential. Anyone with
  both can send traffic through the tunnel. Do not put the key in a public
  ticket, chat, paste bin or command that is logged.
- Keep `server.yaml`, `olcrtc.key` and any YAML with an inline `crypto.key`
  readable only by root and the `olcrtc` group. The dedicated user and the
  systemd unit avoid running a network-facing service as root.
- Rotate the key if it is exposed: generate a new one, update every client, and
  restart all server instances. The old key stops working immediately after
  the restart.
- Leave `debug: false` in normal operation. Enable debug logs only for a
  bounded diagnostic session.
- Do not open an inbound port for OlcRTC. The server only needs outbound
  WebRTC access. Never expose the client's SOCKS listener (`socks.host`) on the
  server.
- Run one process per room. Duplicate server instances publish competing
  tracks in the same call and cause handshake problems for clients.
- Check the call provider's terms of use and keep the meeting room private or
  hard to guess. The call service can see that participants joined; the
  tunnel's payload encryption is provided by OlcRTC's own cryptography.
