# KaiForward call relay

The relay connects the phone to the Android USSD keypad and a browser with
controls for calls, USSD and SMS. The Android app sends SMS through the
[direct SMS API](../firmware/README.md#direct-sms-api). Convex stores messages
separately. Neither SMS upload nor direct sending requires the relay.

> **Call audio is still a work in progress.** Calls can be unreliable and the
> audio can be very quiet. Test USSD separately from microphone and speaker audio.

## Table of contents

- [1. Set up](#1-set-up)
  - [1.1 Provision the phone](#11-provision-the-phone)
- [2. Run](#2-run)
  - [2.1 Browser access](#21-browser-access)
  - [2.2 Calls](#22-calls)
- [3. USSD](#3-ussd)
  - [3.1 Inspect a session on the phone](#31-inspect-a-session-on-the-phone)
- [4. SMS](#4-sms)
  - [4.1 Check the outbox](#41-check-the-outbox)
- [5. Run with systemd](#5-run-with-systemd)
- [6. Troubleshooting](#6-troubleshooting)
- [7. Protocol](#7-protocol)

<a name="set-up"></a>

## 1. Set up

Run these commands from the repository root on the server. You'll need
Python 3.11 or newer, OpenSSL, ADB and a phone with [SMS upload configured](../README.md#471-connect-the-phone-to-convex).
For the examples below, sign the server and phone into Tailscale.

| Connection | Default | Purpose |
| --- | --- | --- |
| Phone to server | TLS on TCP `8769` | Phone authentication, state, commands and audio |
| Browser on server | HTTP on `127.0.0.1:8768` | Web page and `/call` WebSocket |
| Remote browser or Android | HTTPS on `9443` in this example | Reverse proxy to the local web listener, including WebSocket upgrades |

Tailscale is optional. With another proxy, keep the phone's TLS listener
separate and restrict the web endpoint to trusted clients. Anyone who can
access the controls can place calls, send texts and run USSD codes. The
phone token authenticates the phone only.

### 1.1 Provision the phone

Connect the phone over USB with root ADB enabled. Run the setup script on
the server that will hold the credentials.

```sh
python3 -m venv data/relay-venv
data/relay-venv/bin/python -m pip install 'websockets>=13'
python3 -m scripts.call_relay
```

The script writes private files under `data/call-relay-server/` (mode 0600,
ignored by Git). It installs the certificate on the phone and sets `relay_url`.

| File | Purpose |
| --- | --- |
| `token` | Copy of the phone's SMS upload token. The script never prints it. |
| `relay.crt` | Self-signed certificate for the server address, valid for ten years. The phone trusts a copy at `/data/kaiforward/relay-ca.pem`. |
| `relay.key` | Private key for the server. Keep it on the server. |

The address defaults to this machine's Tailscale IPv4 (`tailscale ip -4`).
Use `--host` for another address or a MagicDNS name, `--port` for another
port, and `--serial` to choose a phone. Running it again is safe. It recopies
the token and keeps the certificate unless the address changed, the
certificate expires within 30 days, or `--renew` is given. Rerun it after
changing the phone's token or moving the server.

The phone uses `relay-ca.pem` if present, otherwise `ca.pem`, then the
bundled public roots. A certificate from `tailscale cert` therefore needs no `relay-ca.pem`,
but the phone must then resolve the MagicDNS name. `relay_url` can also be
changed from the keypad (**Settings → Call relay URL**), with
`scripts.settings_native set`, or with `PATCH /v1/settings`. An empty
`relay_url` disables the call relay. The SMS `url` is separate.

<a name="run"></a>

## 2. Run

For local use, start the relay with the command printed by setup. Use the
virtual environment's interpreter in place of `python3`. For remote access,
follow the example below. Run one instance at a time.

<a name="browser-access"></a>

### 2.1 Browser access

On the server, enable HTTPS for the tailnet and restrict access with
Tailscale grants or ACLs. Publish the local web listener.

```sh
tailscale serve --bg --https=9443 8768
```

Replace `SERVER.TAILNET.ts.net` with the hostname from the printed URL.
Omit the scheme and port in `--allow-host`. Keep both in the browser and
[Android app](../android/README.md#build-and-install).

```sh
data/relay-venv/bin/python call-relay/server.py \
  --token-file data/call-relay-server/token \
  --certificate data/call-relay-server/relay.crt \
  --key data/call-relay-server/relay.key \
  --phone-host "$(tailscale ip -4)" \
  --allow-host SERVER.TAILNET.ts.net
```

Visit `http://127.0.0.1:8768` locally or the printed HTTPS URL remotely.
Allow microphone access for calls. Restart the server after changing the
token or certificate. Without `--phone-host`, the phone listener binds to
`0.0.0.0`. Bind to the intended interface explicitly.

### 2.2 Calls

Only one SIM can have a call at a time. The page shows the current SIM and
call state. One browser at a time can stream audio. The relay never records it.

| Action | Control |
| --- | --- |
| Answer an incoming call | **Answer** |
| Dial a number | Enter the number and choose **Call SIM 1** or **Call SIM 2** |
| Join an existing call | **Audio on** |
| End the current call | **Hang up** |

Answering or dialing starts audio automatically. If microphone access fails,
you can still hear the other person but they hear silence. Check the browser
status line for the reason.

<a name="ussd"></a>

## 3. USSD

Current images include both required services. If upgrading an older phone,
build the runtime first so the call helper can reuse its Zig and SQLite inputs.
Install both over root ADB while the phone is idle.

```sh
python3 -m firmware.scripts.build_native
python3 -m firmware.scripts.build_call_relay
python3 -m scripts.update_native --runtime dist/native-runtime --relay-runtime dist/native-call-relay
```

Enter a code such as `*123#` and press **USSD SIM 1** or **USSD SIM 2**. The
page shows the network's answer under the buttons. When the network asks for
a reply, enter the choice, such as `1`, and
press the same SIM's button. **Cancel USSD** ends a waiting or open session.
Codes may contain only digits, `*`, `#` and `+`, up to 40 characters.

Each SIM holds one exchange at a time. A new code can't be sent while the
network has not answered the last one. After 60 seconds without an answer the
exchange is marked failed. A code is sent once, like a call operation, and is
never retried. USSD also works during a call on the same SIM, but not while
the other SIM has a call.

### 3.1 Inspect a session on the phone

The phone keeps only the latest USSD text per SIM in memory. It is not stored,
uploaded to Convex, or written to the phone's radio log. From a root shell on
the phone, you can send, inspect or cancel an exchange without the server.

```sh
kaiforward-native --call 1 ussd '*123#'
kaiforward-native --call 1 ussd-read
kaiforward-native --call 1 ussd-cancel
```

`ussd-read` prints `state` (`idle`, `waiting`, `reply`, `done`, `failed`,
`cancelled`), the network's `message`, its RIL USSD `type` (`-1` if none),
`error` (a modem error, `-1` lost modem connection, `-2` no answer), and an
`id` that changes with every update.

<a name="sms"></a>

## 4. SMS

Use the browser controls with the same firmware as USSD.

Enter the recipient in the number field and the text in the message
box, then press **Text SIM 1** or **Text SIM 2**. The phone sends one segment
and does not split longer texts. Text that fits the GSM default alphabet
(plain Latin letters, digits, common punctuation and a few accents) may be
160 characters, with `^ { } [ ] ~ | \ €` counting as two. Any other character,
such as an emoji, Bengali or a tab, switches the whole message to UCS-2 and
limits it to 70 UTF-16 units (emoji count as two). Recipients are 3 to 20 digits
with an optional leading `+`.

### 4.1 Check the outbox

The phone acknowledges the job as soon as it enters the outbox. The outbox
sends it when the SIM is registered, so a message sent while the SIM is
unavailable shows as queued until the SIM is ready. The status line under the
box then follows the job through `sending` and `sent` or `failed`. A message is
never resent. If the modem connection drops mid-send, the job is marked
`uncertain`, and you should check with the recipient before sending it again.
Sent messages go to Convex like received ones, with `direction` `sent`.

From a root shell on the phone, `kaiforward-native --send 1 NUMBER TEXT`
queues the same way, and `kaiforward-native --call 1 sms-read` prints the SIM's
five most recent jobs as `{"id":…,"status":…}` with no numbers or text.

<a name="systemd"></a>

## 5. Run with systemd

Save the following unit as `/etc/systemd/system/kaiforward-relay.service`.
Replace the paths, server IP, hostname and user. Run it as the account that
owns the private files. Stop any foreground instance before starting the unit.

```ini
[Unit]
Description=KaiForward call relay
After=network-online.target tailscaled.service
Wants=network-online.target

[Service]
User=YOUR_USER
ExecStart=/path/to/kaiforward/data/relay-venv/bin/python /path/to/kaiforward/call-relay/server.py --token-file /path/to/kaiforward/data/call-relay-server/token --certificate /path/to/kaiforward/data/call-relay-server/relay.crt --key /path/to/kaiforward/data/call-relay-server/relay.key --phone-host YOUR_TAILSCALE_IP --allow-host SERVER.TAILNET.ts.net
Restart=on-failure
RestartSec=3
UMask=0077
NoNewPrivileges=true

[Install]
WantedBy=multi-user.target
```

```sh
sudo systemctl daemon-reload
sudo systemctl enable --now kaiforward-relay.service
sudo systemctl status kaiforward-relay.service
```

If the server starts before Tailscale has assigned its IP, the bind fails. The
`Restart=on-failure` setting retries until the address is available.

## 6. Troubleshooting

| Symptom | Check |
| --- | --- |
| Web page loads but the phone stays offline | Verify `relay_url`, the phone's route to TCP 8769, certificate name and server token. Rerun setup after a token or address change. |
| HTTP 403 or WebSocket refused | Verify the hostname in `--allow-host`. The proxy must preserve the host, forward WebSocket upgrades and keep the origin consistent. |
| One-way audio | Check microphone permission, HTTPS or localhost, and whether another browser owns the audio stream. |
| Unknown command result | Check the current call, USSD session or outbox before repeating an operation. |

<a name="protocol"></a>

## 7. Protocol

The phone connection uses a four-byte big-endian length followed by a
one-byte type and payload. The length includes the type and ranges from
1 to 8,192 bytes. Command and result payloads start with a four-byte command
ID. The phone and server use these frame types.

| Type | Payload or action |
| --- | --- |
| 1 `HELLO` | Phone sends `{"protocol":1,"token":"..."}`. Server acknowledges with `{"ok":true}`. |
| 2 `STATE` | Call state and per-SIM `ussd` and `sms` arrays. Entries can be null on older firmware. |
| 3 `DOWNLINK`, 8 `UPLINK` | 320-byte frames of 8 kHz, 16-bit mono PCM |
| 4 `COMMAND` | Call controls, `ussd <code>`, `ussd-cancel` or `sms <number> <text>`. The SMS body runs to the end of the command, including spaces and newlines. |
| 5 `RESULT` | Reply for the matching ID. A queued SMS returns `ok: true` and its `job` ID. |
| 6 `START`, 7 `STOP` | Start audio for the selected SIM or stop streaming |
| 9 `PING` | Keep the phone connection alive |

`tests/test_call_relay.py` covers authentication, framing, command certainty,
audio ownership, and USSD and SMS validation.
