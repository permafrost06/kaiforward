# KaiForward firmware

This firmware turns a Nokia 8110 4G (TA-1059) into an SMS, USSD and call
gateway. It uses GerdaOS for the base system and ramdisk. A native keypad
interface replaces Gecko. The Qualcomm voice driver patch enables in-call
playback for `VoiceMMode1` and `VoiceMMode2`. The kernel and its modules,
including the Wi-Fi driver, must match.

Run PC commands from the repository root. Use this table to choose a procedure.

| Task | Where to start |
| --- | --- |
| First installation or changes to the kernel, modules or ramdisk init files | [Build](#1-build), then [back up and flash](../README.md#42-root-access) |
| Replace native services or scripts on an installed phone | [Update over ADB or SSH](#5-update-over-adb-or-ssh) |
| Change Wi-Fi, destination URLs or credentials | [Settings API](#4-settings-api) |
| Enable remote access | [Tailscale](#6-tailscale-startup) and [SSH](#7-ssh-access) |
| Send SMS from Android | [Direct SMS API](#8-direct-sms-api) |

## Table of contents

- [1. Build](#1-build)
  - [1.1 Source and build directories](#11-source-and-build-directories)
  - [1.2 Prepare the host](#12-prepare-the-host)
  - [1.3 Build the kernel and Wi-Fi module](#13-build-the-kernel-and-wi-fi-module)
  - [1.4 Build the runtime and assemble images](#14-build-the-runtime-and-assemble-images)
  - [1.5 Verify the images](#15-verify-the-images)
- [2. Package and install](#2-package-and-install)
- [3. Configure the phone](#3-configure-the-phone)
  - [3.1 Provision certificates and settings](#31-provision-certificates-and-settings)
  - [3.2 Automatic Wi-Fi time synchronization](#32-automatic-wi-fi-time-synchronization)
- [4. Settings API](#4-settings-api)
  - [4.1 Read and update settings](#41-read-and-update-settings)
  - [4.2 HTTP authentication and errors](#42-http-authentication-and-errors)
  - [4.3 Read device status](#43-read-device-status)
- [5. Update over ADB or SSH](#5-update-over-adb-or-ssh)
  - [5.1 Update over USB](#51-update-over-usb)
  - [5.2 Update remotely](#52-update-remotely)
  - [5.3 Check status and roll back](#53-check-status-and-roll-back)
- [6. Tailscale startup](#6-tailscale-startup)
  - [6.1 Install and sign in](#61-install-and-sign-in)
  - [6.2 Manage the service](#62-manage-the-service)
  - [6.3 Boot and routing](#63-boot-and-routing)
- [7. SSH access](#7-ssh-access)
  - [7.1 Manage SSH and recover a previous installation](#71-manage-ssh-and-recover-a-previous-installation)
- [8. Direct SMS API](#8-direct-sms-api)
  - [8.1 Enable access](#81-enable-access)
  - [8.2 Submit and track messages](#82-submit-and-track-messages)
- [9. Checks and licenses](#9-checks-and-licenses)
  - [9.1 Run the host tests](#91-run-the-host-tests)
  - [9.2 Component licenses](#92-component-licenses)

<a name="build"></a>

## 1. Build

### 1.1 Source and build directories

| Path | Contents |
| --- | --- |
| [native/](native/) | Keypad UI, radio interface client, SMS storage, uploads and init services |
| [relay/](relay/) | TLS transport and PCM audio routing |
| [kernel/](kernel/) | In-call playback patch and stock 3.10.49 configuration from the TA-1059 |
| [sources.json](sources.json) | Pinned Gerda, kernel, WLAN and compiler revisions |
| [scripts/](scripts/) | Source preparation, image assembly and validation |
| `data/` and `dist/` | Untracked downloads, builds and output files at the repository root |

Images contain no Wi-Fi password, token or device configuration. The phone
keeps settings in `/data/kaiforward/config`.

### 1.2 Prepare the host

Use the [Arch Linux dependency command](../README.md#41-build-the-firmware)
on x86-64. For other distributions, install Python 3.12 or newer for archive
extraction, Git, make, GCC, bc, cpio, gzip, e2fsprogs (`debugfs` and `e2fsck`),
zlib and libuuid development headers, and an ARM-capable `objcopy`.

### 1.3 Build the kernel and Wi-Fi module

```sh
python3 -m firmware.scripts.prepare_sources
sh firmware/scripts/build_kernel.sh
```

The pinned Android GCC 4.8 compiler runs on x86-64 Linux. On an ARM64 host,
replace the shell command above with an x86-64 environment such as muvm/FEX.

```sh
python3 -m firmware.scripts.run_in_pty muvm --interactive --tty \
  --gpu-mode=software --fex-image=/usr/share/fex-emu/RootFS/default.erofs \
  --emu=fex /bin/sh "$PWD/firmware/scripts/build_kernel.sh"
```

`GATEWAY_BUILD_ROOT` changes the kernel build directory. `GATEWAY_JOBS` changes
parallelism. Pass the corresponding paths to subsequent commands if changed.
The saved stock configuration can be replaced with `--stock-config` during
source preparation.

### 1.4 Build the runtime and assemble images

Start with new or empty `dist/native-call-kernel/` and `dist/native-images/`
directories. Preserve any previous builds. Build the runtime before
the relay so both use the same verified Zig and SQLite inputs.

```sh
python3 -m firmware.scripts.build_native
python3 -m firmware.scripts.build_call_relay
python3 -m firmware.scripts.prepare_call_kernel
python3 -m firmware.scripts.build_native_image --output dist/native-images
```

| Input | Default and overrides |
| --- | --- |
| Zig and SQLite | Zig 0.15.2 for x86-64 Linux and SQLite 3.50.4 in `data/native-build/`. For a different host, pass `--zig /path/to/zig --sqlite /path/to/sqlite-amalgamation-3500400` to both helper builders. |
| Mbed TLS | The relay builder downloads and checks version 3.6.7. |
| Module stripping | The staging script looks for `arm-linux-gnueabi-objcopy`, `arm-eabi-objcopy` or `arm-none-eabi-objcopy`. Override with `--objcopy /path/to/arm-objcopy` or `GATEWAY_OBJCOPY`. |
| HTTPS trust | The image builder copies the host's public CA bundle. Use `--ca-bundle` to select another file. |

### 1.5 Verify the images

Kernel staging checks source revisions, the patch, module release and symbol
CRCs, and preserves Gerda's 46 appended device trees. It needs no previously
built boot image or saved modules. The image builder creates a fresh native
ramdisk with traversable mount directories and short legacy init service
names. It disables `b2g`, `rilproxy` and `api-daemon`, installs both helpers and
the matching modules, then checks boot layout, payload hashes, executable
modes and a clean ext4 filesystem.

Check `dist/native-images/` for the following files.

| File | Expected contents |
| --- | --- |
| `boot.img` | Kernel, device trees and ramdisk (26,165,248 bytes) |
| `system.img` | System filesystem (838,860,800 bytes) |
| `manifest.json`, `validation.json` and `SHA256SUMS` | Build metadata, validation results and checksums |

To repeat validation on an existing build, run the following command.

```sh
python3 -m firmware.scripts.build_native_image \
  --output dist/native-images --validate-only
```

<a name="package-and-configure"></a>

## 2. Package and install

First follow the [backup instructions](../README.md#43-back-up-the-phone).
Replace `YOUR-BACKUP` with the directory containing the stock `boot.img` and
`system.img`. The flasher creates both install and restore packages.

```sh
python3 -m scripts.flasher native \
  --system dist/native-images/system.img --boot dist/native-images/boot.img \
  --restore-from backups/YOUR-BACKUP
```

Follow the [microSD and stock recovery instructions](../README.md#44-flash-firmware-from-recovery)
to install or restore. Building and packaging leave the phone untouched.
Image validation cannot test radio registration, call audio or carrier
behavior. Verify those on the device before relying on a new build.

## 3. Configure the phone

For ordinary setup, use the [Wi-Fi guide](../README.md#45-set-up-wi-fi)
and [Convex settings](../README.md#471-connect-the-phone-to-convex). Use
the full provisioning command below if you also need custom certificates.

The SMS service uploads to the `/v1/messages` receiver protocol, implemented
by the Convex receiver in [`receiver/`](../receiver/README.md). The call
helper connects separately to `relay_url` (`tls://host[:port]`, port 8769 by
default), served by [`call-relay/`](../call-relay/README.md). Both
authenticate with the receiver token. The helper verifies the relay with
`/data/kaiforward/relay-ca.pem` when available. Otherwise it uses `ca.pem` or
the bundled roots. It reconnects when `relay_url` or `token` changes. An empty
`relay_url` disables it.

### 3.1 Provision certificates and settings

Create a private receiver configuration containing `{"token":"YOUR_UPLOAD_TOKEN"}`.
Replace the paths and addresses with your own. The password prompt hides
input. Enter `OPEN` for an open network or leave it blank to keep the value
in the PC's saved configuration.

```sh
python3 -m scripts.configure_native \
  --ssid 'Your Wi-Fi network' \
  --receiver-url 'https://receiver.example/v1/messages' \
  --receiver-config /path/to/private-receiver-config.json \
  --ca /path/to/receiver-ca.pem \
  --relay-url 'tls://100.64.0.1:8769' --relay-ca /path/to/relay.crt
```

By default this prepares files in `data/native-settings/`. Add `--install`
to copy them over root ADB and request a reload. Use `--serial SERIAL` to
choose a phone. The keypad can change Wi-Fi and destination settings.
Provision certificates from the PC.

> Full provisioning replaces the phone's configuration with the PC copy.
> It takes `app_token` from the saved PC configuration or leaves it empty.
> For individual changes, use a partial settings update instead.

<a name="automatic-wi-fi-time-synchronization"></a>

### 3.2 Automatic Wi-Fi time synchronization

The Wi-Fi supervisor starts BusyBox NTP after Wi-Fi has a default route and
keeps it running to correct clock drift. It stops the client when Wi-Fi goes
away and restarts it after reconnects or client failures. This restores the
clock automatically after battery removal, allowing HTTPS uploads and Tailscale
to recover. A clock correction requests an immediate SMS upload retry.

The client uses Cloudflare's [published NTP addresses](https://developers.cloudflare.com/time-services/ntp/usage/),
`162.159.200.1` and `162.159.200.123`, so startup does not depend on DNS or TLS.
The Wi-Fi network must allow outbound UDP port 123. Diagnostics are in
`/data/kaiforward/ntp.log`. Check the phone's time with `adb shell date -u`.

<a name="settings-api"></a>

## 4. Settings API

### 4.1 Read and update settings

Create `data/settings.json` with only the fields you want to change.
For example, `{"ssid":"Home","password":"YOUR_PASSWORD"}` updates Wi-Fi.
With the phone connected over root ADB, run these commands.

```sh
python3 -m scripts.settings_native set data/settings.json
python3 -m scripts.settings_native get
```

Use `--serial SERIAL` before the subcommand when multiple phones are connected.
The setter stages a private file and removes it even on failure. The following
lower-level equivalents are useful when diagnosing a provisioning problem.

```sh
adb shell /system/bin/kaiforward-native --settings
adb push data/settings.json /data/kaiforward/settings-input.json
adb shell 'chmod 600 /data/kaiforward/settings-input.json && /system/bin/kaiforward-native --settings-set < /data/kaiforward/settings-input.json'
adb shell rm /data/kaiforward/settings-input.json
adb shell /system/bin/kaiforward-native --settings-key
```

`--settings-set` accepts a JSON object on standard input, up to 16,384 bytes.
All values are strings. An omitted field retains its value.

| Field | Value | Empty string |
| --- | --- | --- |
| `ssid` | Wi-Fi name | Clear saved network |
| `password` | Wi-Fi password | Use an open network |
| `url` | Receiver HTTPS URL ending in `/v1/messages` | Disable uploads |
| `token` | Upload and relay token | Disable uploads and prevent relay authentication |
| `relay_url` | `tls://host[:port]` | Disable the relay |
| `app_token` | Android read and send token | Disable direct SMS access |

An unknown field, duplicate key, invalid credential or control character
rejects the whole patch. The service saves the configuration atomically with
mode 0600, requests `reload` and `sync`, and refreshes idle keypad pages.
Legacy `device_id` entries are ignored and dropped on the next save.

### 4.2 HTTP authentication and errors

The existing SMS service hosts HTTP on `0.0.0.0:8768`, so ordinary runtime
updates enable it without new init services. `--settings-bind IPv4` and
`--settings-port PORT` override the listener when launching the daemon manually.
If the listener cannot start, SMS and call handling continue. Nonblocking
clients have bounded buffers and five-second deadlines.

HTTP clients use `Authorization: Bearer <settings-key>` for both
`GET /v1/settings` and `PATCH /v1/settings`. Patches require
`Content-Type: application/json` and a `Content-Length`. Chunked bodies are
unsupported. A successful response contains `ssid`, `url`, `relay_url`,
`password_set`, `token_set`, and `app_token_set`, with no passwords, receiver tokens, or access keys. Responses disable caching.

| HTTP status | Cause |
| --- | --- |
| 400 | Invalid request |
| 401 | Missing or incorrect settings key |
| 404 or 405 | Unknown path or unsupported method |
| 409 | Another settings writer is busy |
| 413 or 415 | Oversized request or wrong content type |
| 500 | Storage failure |

The access key is generated from `/dev/urandom`, saved privately in
`/data/kaiforward/settings.key`, and retained across reboot and runtime updates.
It is independent of the receiver token. To rotate it, stop `kaiforward-sms`,
remove `settings.key` over root ADB, and start the service. Retrieve the new key
with `scripts.settings_native key`.

### 4.3 Read device status

`GET /v1/status` uses the same key and returns live phone state as JSON.
Other methods return 405. Values the phone cannot read are `null`.

- `time` (Unix ms) and `uptime` (seconds).
- `battery`: `level` (percent), `status` (`charging`, `discharging`, `full`,
  `not charging`), `charging`, `plugged` (`usb`, `ac`, or `null`),
  `temperature` (°C), and `voltage_mv`.
- `wifi`: `connected` (wlan0 carrier), `configured_ssid`, the supplicant's
  `state` (such as `completed` or `scanning`) and associated `ssid`, `ip`,
  `signal_dbm`, `link_mbps`, and `frequency_mhz`. The driver leaves
  `/proc/net/wireless` empty, so `--scan-wifi` saves wpa_supplicant `STATUS`
  and `SIGNAL_POLL` results to `wifi.link` about every 10 seconds. Results
  older than a minute are ignored.
- `sims`: one object per slot with `state` (the label shown on screen, such as
  `registered`, `searching`, `absent`, or `disconnected`), `connected` (rild
  socket), `radio_on`, `sim` (`ready`, `pin`, `puk`, `absent`, `error`,
  `initializing`, `unknown`), `registered`, and `call`.
- `call`: `active`, `slot`, `state` (`idle`, `active`, `holding`, `dialing`,
  `alerting`, `incoming`, `waiting`), and `incoming`. Numbers are not exposed.
- `messages`: `pending_upload`, `received`, `sent`, `undecoded` raw PDUs,
  `incomplete` multipart groups, and `outbox` counts by status (`queued`,
  `submitting`, `sent`, `failed`, `uncertain`).
- `upload`: `configured` (URL and token set), `state` (`idle`, `syncing`,
  `retrying`), and `updated`, the uploader's last status time in Unix ms.

See the [ADB and curl examples](../README.md#5-change-settings-over-adb-or-http).
HTTP has no TLS, so use an ADB forward or a trusted LAN. A Wi-Fi change can
disconnect a LAN client before it receives the response. Read settings after
reconnecting. CA bundles remain provisioned with `scripts.configure_native`.

<a name="update-over-adb-or-ssh"></a>

## 5. Update over ADB or SSH

Use this for the native executable, Wi-Fi and DHCP scripts, SSH and Tailscale
startup scripts, font license and optional call helper. Run updates while
idle. They briefly interrupt Wi-Fi, Tailscale and call handling. The files
persist across reboots. Keep the printed rollback command.

### 5.1 Update over USB

Check compatibility before building and installing the runtime.

```sh
python3 -m scripts.update_native --check
python3 -m scripts.update_native --build
```

`--build` downloads and checksum-verifies the pinned Zig/SQLite inputs in
this project's `data/native-build/`, then reuses those archives on later
builds. `--build-root` optionally selects a different cache directory. Pass `--zig` and
`--sqlite`, as with `firmware.scripts.build_native`, to use your own toolchain.
To skip compilation, install an existing build.

```sh
python3 -m scripts.update_native --runtime dist/native-runtime
```

To update the call helper, build it with `firmware.scripts.build_call_relay`,
then add `--relay-runtime dist/native-call-relay` to the updater. `--build`
builds only the native runtime. Use `--serial <serial>` to select a phone.

### 5.2 Update remotely

For SSH, first verify the phone's host key and confirm that
`ssh -o BatchMode=yes root@nokia8110 id -u` prints `0`. Substitute your phone's
address or OpenSSH alias and configure its key and port in `~/.ssh/config`.
Use `--ssh` in place of `--serial`. Transfers use SSH stdin and need no SFTP.
Start with the read-only check, then choose one install command.

```sh
python3 -m scripts.update_native --ssh nokia8110 --check
```

To build and install just the native runtime, run the following command.

```sh
python3 -m scripts.update_native --ssh nokia8110 --build
```

Alternatively, install both previously built components.

```sh
python3 -m scripts.update_native --ssh nokia8110 --runtime dist/native-runtime --relay-runtime dist/native-call-relay
```

### 5.3 Check status and roll back

SSH installs and rollbacks print a unique run ID before launch. The worker
continues on the phone while Wi-Fi and Tailscale stop. The client polls for
up to five minutes. If it times out or you close the terminal, use the printed
status command once the phone is reachable. This only reads the result and
log. Omit `--ssh nokia8110` to check the same run over root ADB.

```sh
python3 -m scripts.update_native --ssh nokia8110 --status RUN_ID
```

To undo an installation, use the update ID printed during installation.

```sh
python3 -m scripts.update_native --ssh nokia8110 --rollback UPDATE_ID
```

Each attempt stores `log` and a final exit code in `result` under
`/data/kaiforward/updates/UPDATE_ID/RUN_ID/`. Zero means success.
A missing result leaves the outcome unknown. Check the log and running
services before attempting another update. Rollback uses the original
update ID and gets its own run ID.

Before replacing anything, the updater rejects stale sources, damaged
payloads, non-ARM binaries and mismatched init definitions. It stages and
hash-checks the bundle in `/data/kaiforward/updates/UPDATE_ID/`, runs a small
ARM execution check, and backs up the installed files. It stops native
services, copies each replacement to a sibling temporary file, renames it
into place, checks installed hashes and restarts the previously running
services. It restores `/system` to read-only if it started that way.
Settings, certificates and the SMS database are preserved. Updates briefly
interrupt native services, Wi-Fi and call handling. Run them while idle.

An ordinary installation error or termination signal triggers restoration of the
previous runtime. Backups remain on the phone, and the updater prints the
command to undo a successful update.

```sh
python3 -m scripts.update_native --rollback UPDATE_ID
```

If ADB drops, reconnect and inspect the services with `--check`
before retrying. A power cut or forced kill can interrupt the multi-file
transaction. After reboot, if a stale `/data/kaiforward/update.lock` remains
and no updater is running, remove that empty directory with root ADB, then
run `--rollback UPDATE_ID` using the ID under the phone's `updates/`
directory. Keep the backup directory until the update has been tried on
hardware. A startup check only proves that the processes remain running.

Kernel/Wi-Fi-module changes and edits to ramdisk init definitions still use
the image build and recovery-flash workflow. Receiver settings use
`scripts.configure_native`, `scripts.settings_native`, the HTTP API, or the
keypad UI, independently of code updates.

<a name="tailscale-startup"></a>

## 6. Tailscale startup

### 6.1 Install and sign in

Connect the phone to Wi-Fi and to your PC over root ADB. Run the installer.

```sh
python3 -m scripts.tailscale install
```

It downloads the tested static ARM version pinned in
`native/tailscale-inputs.json`, verifies its SHA-256 and architecture, supplies
a public CA bundle, and installs the runtime and startup script. Existing login
state stays on the phone. For a new node, open the printed login link and then
run `python3 -m scripts.tailscale status` to confirm it joined your tailnet.

On older native installations, it backs up the actual boot partition on both
the phone and PC, appends only the Tailscale service to the existing native init
file, and checks every other ramdisk file plus the kernel/DTBs remain unchanged.
It rejects unsupported layouts and trailing signatures. Boot writes are verified
by readback. When the service is already present, its boot image is unchanged.
Repeating an identical installation skips payload replacement too.

The installer never reboots. It starts the supervisor manually when init has
not loaded the service yet. Restart the phone yourself to activate a newly
added init service. Boot/kernel changes from other work must not be rolled back
using an older Tailscale installation ID. The rollback command rejects that.

### 6.2 Manage the service

Management commands work before and after the first reboot.

| Command | When to use it |
| --- | --- |
| `python3 -m scripts.tailscale status` | Check the service and tailnet connection |
| `python3 -m scripts.tailscale login` | Request a login link when authentication is needed |
| `python3 -m scripts.tailscale stop` | Stop the current session |
| `python3 -m scripts.tailscale start` | Start the service again |

To restore the previous installation, use the ID from the installer.

```sh
python3 -m scripts.tailscale rollback INSTALLATION_ID
```

`stop` stops the current session while retaining login and boot startup. Rollback
restores the preceding binaries, script and boot image while retaining login
state. Ordinary installation/rollback failures run recovery on the phone.
A power cut or forced kill can still interrupt the transaction. Its saved bundles
remain under `/data/kaiforward/tailscale-installs/`, and verified PC boot backups
live under `backups/tailscale/`. A stale installation lock after such an
interruption needs inspection before removal.

Use `--serial <serial>` before the subcommand to select a phone. For offline
installation, supply a verified archive and CA bundle.

```sh
python3 -m scripts.tailscale --serial SERIAL install \
  --archive /path/to/tailscale_1.104.1_arm.tgz \
  --ca-bundle /path/to/public-ca-bundle.pem
```

The local archive must match the pinned digest. `--cache <directory>` changes
the download/extraction cache from `data/tailscale-install/`.

### 6.3 Boot and routing

The `kf-tailscale` init service runs `/system/kaiforward/tailscale.sh`. Provision
the static ARM `tailscale` and `tailscaled` binaries and a public
`ca-certificates.crt` bundle in `/data/kaiforward/tailscale/`, with that directory
mode 0700 and the binaries executable. The firmware images include the startup
script. The separately provisioned binaries and authenticated `state/` directory
remain on `/data` across boot/system image updates.

The service waits for Android's Wi-Fi default route, creates the TUN device link,
and maintains the routing rule required by Tailscale's marked outer packets.
It restarts the daemon if it exits and restores the rule if netd removes it.
Authenticated state retains the running preference, so boot needs no new login.
The current integration uses Wi-Fi, leaves Android DNS unchanged, and does not
select an exit node or accept subnet routes.

After boot, inspect or stop the service through root ADB.

```sh
adb shell '/data/kaiforward/tailscale/tailscale --socket=/data/kaiforward/tailscale/tailscaled.sock status'
adb shell stop kf-tailscale
adb shell start kf-tailscale
```

Adding the init service to an older installation requires a boot image update.
Editing the script thereafter is supported by the native runtime updater.

<a name="ssh-access"></a>

## 7. SSH access

Use root ADB to install [Dropbear](https://github.com/mkj/dropbear).
Supply your Ed25519 public key and replace `PHONE_IP` with the phone's
Wi-Fi or Tailscale address.

```sh
python3 -m scripts.ssh install --public-key /path/to/key.pub
ssh root@PHONE_IP
```

The installer downloads verified build inputs, builds the static ARM server on the PC,
and reuses valid builds from `data/ssh-install/`. Add `--cache <directory>` to
change that cache, `--zig /path/to/zig` to use your own compiler, or
`--runtime dist/ssh-runtime` to install a runtime built separately with
`python3 -m firmware.scripts.build_ssh`. Linux, Python 3.11+, make and
`ssh-keygen` are required. Zig is prepared automatically if needed.

The installer checks the runtime and transfers, verifies a boot backup and
prints a rollback command. It adds `kf-ssh` without changing the kernel or
other startup services. SSH starts immediately. Restart the phone yourself when ready to load
the new init service. The installer never reboots. Repeating an identical
install skips payload and boot writes, retains the enabled/disabled setting,
and retains host keys.

Only the `root` account exists. Password authentication is compiled out.
Host keys, authorized keys and binaries live in `/data/kaiforward/ssh` and
survive firmware updates. Installation replaces `authorized_keys` with the
supplied key. Port 22 listens on Wi-Fi and Tailscale. TCP forwarding is disabled.
Shell commands and interactive terminals work. This build has no SFTP server.
Use ADB for general file transfers or the SSH updater for native code.
The upstream license is installed beside the server.

### 7.1 Manage SSH and recover a previous installation

| Command | Effect |
| --- | --- |
| `python3 -m scripts.ssh status` | Inspect the service over ADB |
| `python3 -m scripts.ssh stop` | Stop SSH and keep it disabled across reboots |
| `python3 -m scripts.ssh start` | Re-enable and start SSH |

To roll back, use the ID printed by the SSH installer.

```sh
python3 -m scripts.ssh rollback INSTALLATION_ID
```

Rollback restores the previous payload and boot image. It refuses to
overwrite later boot changes.
It retains generated host keys. Add `--serial <serial>` before the subcommand
when multiple phones are connected. To connect over USB, forward port 22.

```sh
adb forward tcp:2222 tcp:22
ssh -p 2222 root@127.0.0.1
```

<a name="direct-sms-api"></a>

## 8. Direct SMS API

The Android app sends SMS directly to the phone's HTTP listener on port
8768. Sending works independently of the relay connection.

### 8.1 Enable access

Set `app_token` to the same value as `KAIFORWARD_READ_TOKEN` in Convex.
Leave `token` unchanged. The settings key controls configuration, while the
app token authorizes SMS requests. An empty app token disables the SMS API.
Changes apply on the next request.

If upgrading firmware that predates `app_token`, update both the native
runtime and call helper. Follow the [update instructions](#5-update-over-adb-or-ssh).

Enable HTTPS for the tailnet. Open a shell on the phone with `adb shell` or
`ssh root@PHONE_IP`. Check existing Serve routes before assigning a port.

```sh
cd /data/kaiforward/tailscale
./tailscale --socket="$PWD/tailscaled.sock" serve status
./tailscale --socket="$PWD/tailscaled.sock" serve --bg --https=443 8768
```

If another service uses port 443, substitute `--https=8443` and include that
port in `SMS_URL` before [building the app](../android/README.md#build-and-install).
Serve terminates HTTPS on the phone and proxies to its local service.
See the [Tailscale Serve reference](https://tailscale.com/docs/reference/tailscale-cli/serve).

### 8.2 Submit and track messages

All three SMS endpoints require `Authorization: Bearer <app_token>` and disable caching.

- `GET /v1/sms` verifies access and returns `{"slots":[1,2]}`. Both SIMs can queue
  SMS even when not registered. Transmission waits until the chosen SIM is ready.
- `POST /v1/sms/send` accepts JSON with exactly `requestId` (a lowercase UUID),
  `slot` (1 or 2), `number`, and `text`. It returns 202 with the outbox `job`,
  `slot`, and `status`. It validates the same recipient and one-segment limits
  as `--send`. Content-Type must be application/json with a Content-Length.
- `GET /v1/sms/requests/<requestId>` returns the job, SIM and latest status,
  without recipients or message contents. Unknown IDs return 404.

Request IDs and queued jobs commit atomically to SQLite. Repeating a request
with the same ID and payload returns the same job, including after a service
restart. Reusing an ID with a different payload returns 409. Clients should
save the ID before submitting and recover lost responses with GET. Do not
create another ID automatically after a timeout. A queued job is not a delivery
receipt. The existing radio path sends once and marks interrupted submissions
uncertain. Invalid payloads return 400, invalid credentials 401, disabled SMS
access 503, and storage failures 500. Existing settings/status access continues
to require the settings key.

While an SMS is queued, the radio worker refreshes stale registration state
at most every 15 seconds. Once submitted, it waits up to three minutes for the
modem result. A disconnect or expired result remains uncertain and is never
automatically resent. The recipient may already have received it.

<a name="checks-and-licenses"></a>

## 9. Checks and licenses

### 9.1 Run the host tests

Install GCC, SQLite development headers, curl, OpenSSL and the relay's
Python dependency. From the repository root, run the suite in an isolated
environment.

```sh
python3 -m venv data/test-venv
data/test-venv/bin/python -m pip install 'websockets>=13'
data/test-venv/bin/python -m unittest discover -s tests -v
```

The tests use synthetic modem sockets and a receiver fixture under
`tests/support/`. No phone connection is needed. They cover SMS decoding/durability/retries/TLS, call
control, Wi-Fi configuration, settings commands/HTTP authentication and updates,
Binder permissions, startup and kernel session selection. Update tests run the install/rollback shell transaction against a
disposable host filesystem, including transfer corruption, partial-copy
failures, termination signals and startup crashes. They do not prove carrier
or hardware behavior.

### 9.2 Component licenses

The embedded font retains its license in `native/FONT-LICENSE.txt`. SQLite is
public domain and Mbed TLS is Apache-2.0 OR GPL-2.0-or-later. The Linux kernel
and its integrated playback patch are GPL-2.0-only. Gerda's system includes
third-party components with their respective upstream licenses. Downloaded
sources retain their license files. These component licenses also apply when
distributing firmware images. The root MIT license covers KaiForward's own
userspace code.
