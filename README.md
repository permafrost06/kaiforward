# KaiForward

KaiForward lets me use my Bangladeshi numbers from Denmark while my Robi and
Teletalk SIMs stay in a Nokia 8110 4G in Bangladesh. I can send and receive
texts, make and receive calls, and use USSD. That lets me get OTPs, access
mobile banking in Bangladesh, and keep using WhatsApp with my Bangladeshi
number.

<p align="center">
  <a href="docs/images/nokia-8110.jpg"><img src="docs/images/nokia-8110.jpg" width="28%" alt="Nokia 8110 4G running KaiForward"></a>
  <a href="docs/images/inbox.png"><img src="docs/images/inbox.png" width="16%" alt="Android inbox with messages from both SIMs"></a>
  <a href="docs/images/conversation.png"><img src="docs/images/conversation.png" width="16%" alt="Forwarded SMS conversation"></a>
  <a href="docs/images/keypad.png"><img src="docs/images/keypad.png" width="16%" alt="Android USSD keypad"></a>
  <a href="docs/images/ussd.png"><img src="docs/images/ussd.png" width="16%" alt="Active bKash USSD menu"></a>
</p>

## Table of contents

- [1. Why I built it](#1-why-i-built-it)
- [2. How I got two-way call audio working](#2-how-i-got-two-way-call-audio-working)
- [3. Why KaiForward?](#3-why-kaiforward)
- [4. Installation and setup](#4-installation-and-setup)
  - [4.1 Build the firmware](#41-build-the-firmware)
  - [4.2 Root access](#42-root-access)
  - [4.3 Back up the phone](#43-back-up-the-phone)
  - [4.4 Flash firmware from recovery](#44-flash-firmware-from-recovery)
    - [4.4.1 Install the custom firmware](#441-install-the-custom-firmware)
  - [4.5 Set up Wi-Fi](#45-set-up-wi-fi)
  - [4.6 Install Tailscale and SSH](#46-install-tailscale-and-ssh)
  - [4.7 Deploy the SMS receiver on Convex](#47-deploy-the-sms-receiver-on-convex)
    - [4.7.1 Connect the phone to Convex](#471-connect-the-phone-to-convex)
  - [4.8 Set up USSD and call forwarding](#48-set-up-ussd-and-call-forwarding)
  - [4.9 Build and use the Android app](#49-build-and-use-the-android-app)
    - [4.9.1 Set up SMS sending on the KaiForward device](#491-set-up-sms-sending-on-the-kaiforward-device)
    - [4.9.2 Configure and install the app](#492-configure-and-install-the-app)
- [5. Change settings over ADB or HTTP](#5-change-settings-over-adb-or-http)
  - [5.1 HTTP access key](#51-http-access-key)
- [6. Update native code over ADB or SSH](#6-update-native-code-over-adb-or-ssh)
- [7. License](#7-license)

## 1. Why I built it

Teletalk didn't offer roaming in Denmark. With Robi, I'd have to fill out
a lot of paperwork, pay a deposit, and switch to postpaid. Even then, I was
told I'd be charged BDT 193 for each day my phone connected to 4G,
even if I never used any mobile data.

I knew I'd get a Danish number after moving, but updating my phone number
on every account one by one wasn't practical. I have almost 500 accounts,
and I'm not even sure which ones have my phone number.

I also needed access to my mobile banking account in Bangladesh. When I first
arrived in Denmark, I relied on my Bangladeshi bank cards. My banks couldn't
send OTPs to a Danish number. They also sent the codes by email, but the
payment request often expired before the email arrived.

I had a Nokia 8110 4G collecting dust, so I decided to put it to good use.
I installed custom firmware with Tailscale and SSH support. It forwards
incoming SMSes to a web service. I use the Android app for texts and USSD.

## 2. How I got two-way call audio working

The phone could already capture the other person's voice and send it to my
browser through the [call relay](call-relay/README.md). The tricky part was
getting audio from my browser's microphone back into the cellular call.

The Qualcomm voice driver in the Linux kernel
[was patched](firmware/kernel/kaiforward_incall_playback.h) to support two
voice sessions its in-call playback code previously skipped, `VoiceMMode1`
and `VoiceMMode2`. Each session was mapped to its corresponding playback port
so the relay can feed my voice directly into the active call on either SIM.

## 3. Why KaiForward?

The Nokia 8110 4G originally ran KaiOS. I took GerdaOS, a stripped-down
version of KaiOS, and modified it further. That's where the “Kai” comes
from. It forwards calls and texts, so “KaiForward.”

Also, I'm not very good at names.

## 4. Installation and setup

### 4.1 Build the firmware

These steps target the **Nokia 8110 4G (TA-1059)**. The instructions assume
an x86-64 PC running Arch Linux because that's what I used to build the
firmware. The examples use the repository root as the working directory.
For ARM Linux hosts and other build options, see
the [firmware build instructions](firmware/README.md#build).

Install the build tools and the utilities used for backup and flashing.

```sh
sudo pacman -S --needed base-devel git python curl ca-certificates xz unzip \
  bc cpio gzip e2fsprogs zlib util-linux-libs arm-none-eabi-binutils \
  android-tools openssl openssh
```

Build the firmware from the repository root. The scripts download and verify
Zig and SQLite automatically. Use an empty or new output directory.

```sh
python3 -m firmware.scripts.prepare_sources
sh firmware/scripts/build_kernel.sh
python3 -m firmware.scripts.build_native
python3 -m firmware.scripts.build_call_relay
python3 -m firmware.scripts.prepare_call_kernel
python3 -m firmware.scripts.build_native_image --output dist/native-images
```

Verify that `dist/native-images/` contains `boot.img`, `system.img` and
`validation.json`.

### 4.2 Root access

Connect the phone over USB with debugging enabled (`*#*#33284#*#*`) and check
that it appears in `adb devices`.

On stock KaiOS, you need temporary root access to read the
partitions for the backup. If you're already running Gerda with root ADB,
skip ahead to [the backup](#43-back-up-the-phone).

```sh
python3 -m scripts.access
```

Then open **http://127.0.0.1:8767** in the phone's browser and press
**Enable temporary access**. The command returns once the shell answers.

> The page (`scripts/access.html`) calls the firmware's `startUniversalCommand`
> API, which the browser can reach on this firmware. The root `b2g` system
> process runs the command: `busybox telnetd` bound to the phone's loopback
> interface. Nothing is installed, and rebooting the phone stops it. The page is
> served from the PC through an ADB reverse tunnel; the phone's browser does not
> open `file://` addresses. `scripts/root_shell.py` reaches the shell through an
> ADB forward from PC port 12323 to phone port 2323.

### 4.3 Back up the phone

Keep the phone connected and save a full backup on your PC using this command.

```sh
python3 -m scripts.backup
```

The backup goes into `backups/<serial>-<timestamp>/`. The next step requires
both `boot.img` and `system.img`.

You can also back up specific partitions. First, list the available partitions.

```sh
python3 -m scripts.backup --list
```

Then pass the names of the partitions you want to back up. For example, to
back up just `boot` and `system`, run the following command.

```sh
python3 -m scripts.backup boot system
```

To resume an interrupted backup, use `python3 -m scripts.backup --resume backups/<dir>`.

### 4.4 Flash firmware from recovery

`scripts.flasher` builds two small signed packages for the phone's stock
recovery: one flashes the given images, the other restores stock firmware to the
same partitions. Each writes `system`, then `boot`, from images kept on the
microSD card. Replace the example backup path with the directory you just
created.

```sh
python3 -m scripts.flasher native \
  --system dist/native-images/system.img --boot dist/native-images/boot.img \
  --restore-from backups/YOUR-BACKUP
```

The results go into `dist/native/`, laid out as they go in the card's `kaiforward/` folder:

- `native.zip` and `native/`, which flash the given images,
- `native-restore.zip` and `native-restore/`, which restore stock.

#### 4.4.1 Install the custom firmware

1. Copy the contents of `dist/native/` into a `kaiforward/` folder at the root
   of the microSD card.
2. Power off the phone and make sure the microSD card is inserted.
3. Hold **D-pad Up** while pressing **Power** to enter recovery.
4. Choose **Apply update from SD card**.
5. Select `kaiforward/native.zip` and wait for the installation to finish.
6. Choose **Reboot system now**.

To restore stock firmware, follow the same steps and select
`kaiforward/native-restore.zip` in step 5. Recovery saves a log in the
package's image folder on the card, such as `kaiforward/native/flash.log`.

> The package refuses to write anything unless both conditions hold.
>
> - Every image matches the hash and size recorded in the package.
> - Every target partition is unmounted and has the same size as its image.

> Stock recovery only accepts packages signed with the AOSP test key. The
> recovery updater, busybox and test key are in `scripts/recovery/`, which
> documents their sources and licenses. The flasher requires all three.
> Signing uses `openssl`, and its output is byte-identical to AOSP
> `signapk -w`, so Java is not needed.

### 4.5 Set up Wi-Fi

With the phone connected over USB, create a private `data/settings.json`
on your PC. The `data/` directory is ignored by Git.

```json
{"ssid":"Your Wi-Fi","password":"your-password"}
```

Apply the settings over ADB and check the saved network name.

```sh
python3 -m scripts.settings_native set data/settings.json
python3 -m scripts.settings_native get
```

### 4.6 Install Tailscale and SSH

Once Wi-Fi is working, use root ADB over USB to install
Tailscale and open the login link it prints on your PC.

```sh
python3 -m scripts.tailscale install
python3 -m scripts.tailscale status
```

Install key-only root SSH using your Ed25519 public key. Host keys persist
across reboots.

```sh
python3 -m scripts.ssh install --public-key ~/.ssh/id_ed25519.pub
```

Both installers save verified boot backups and print rollback instructions.
Neither reboots the phone. If either installer changed the boot image, restart
the phone after both installations to load the new startup services.

SSH should now work over both Wi-Fi and Tailscale. Use the phone's local
IP address or its Tailscale domain name in place of these examples.

```sh
ssh root@192.168.1.42
ssh root@nokia8110.example.ts.net
```

For offline installation, service management, USB access and rollback, see
the [Tailscale](firmware/README.md#tailscale-startup) and
[SSH](firmware/README.md#ssh-access) instructions.

### 4.7 Deploy the SMS receiver on Convex

The phone uploads incoming SMSes to [Convex](receiver/README.md). The Android
app reads them from the same deployment. Run `openssl rand -hex 32` twice
to generate two different tokens: `KAIFORWARD_TOKEN` and `KAIFORWARD_READ_TOKEN`.

Run the following commands. Sign in to Convex when prompted and create or
select a project. This example uses a development deployment.

```sh
cd receiver
npm ci
npx convex dev --once
npx convex env set KAIFORWARD_TOKEN
npx convex env set KAIFORWARD_READ_TOKEN
cd ..
```

Open `https://YOUR-DEPLOYMENT.convex.site/health` and check for `{"ok":true}`.

#### 4.7.1 Connect the phone to Convex

Replace the contents of `data/settings.json` with the following fields,
using your deployment name and the two token values you set in Convex.
The phone keeps its saved Wi-Fi settings.

```json
{
  "url": "https://YOUR-DEPLOYMENT.convex.site/v1/messages",
  "token": "KAIFORWARD_TOKEN",
  "app_token": "KAIFORWARD_READ_TOKEN"
}
```

Connect the phone over USB and apply the settings.

```sh
python3 -m scripts.settings_native set data/settings.json
```

### 4.8 Set up USSD and call forwarding

You can run the [relay](call-relay/README.md) on any server that supports
HTTPS and secure WebSockets for the app and browser, plus a separate TLS
connection from the phone (TCP port 8769 by default).

Tailscale is a good, simple option here. The example below uses Tailscale Serve.

Before running the commands below, connect the phone to the server over USB.
The setup script copies the upload token from the phone, creates a TLS
certificate and configures the relay connection. You'll need Python 3.11 or
newer on the server.

```sh
python3 -m venv data/relay-venv
data/relay-venv/bin/python -m pip install 'websockets>=13'
python3 -m scripts.call_relay
tailscale serve --bg --https=9443 8768
```

Start the relay. Replace `SERVER.TAILNET.ts.net` with the hostname from the
URL printed by Tailscale Serve, without `https://` or the port.

```sh
data/relay-venv/bin/python call-relay/server.py \
  --token-file data/call-relay-server/token \
  --certificate data/call-relay-server/relay.crt \
  --key data/call-relay-server/relay.key \
  --phone-host "$(tailscale ip -4)" --allow-host SERVER.TAILNET.ts.net
```

**Call forwarding is still a work in progress.** Calls are a bit unreliable
and the audio is very quiet. To try it, open the relay's HTTPS URL in a browser.

### 4.9 Build and use the Android app

#### 4.9.1 Set up SMS sending on the KaiForward device

Open a shell on the device using `ssh root@nokia8110` or `adb shell`.
Use [Tailscale Serve](firmware/README.md#direct-sms-api) to forward HTTPS
requests on port `443` to the phone's SMS service on local port `8768`.

```sh
cd /data/kaiforward/tailscale
./tailscale --socket="$PWD/tailscaled.sock" serve --bg --https=443 8768
```

Save the HTTPS URL that Tailscale prints for `SMS_URL` in the next step.

#### 4.9.2 Configure and install the app

Before building, replace the three URLs in the Android source with your own.

| Setting | HTTPS address |
| --- | --- |
| [`RECEIVER_URL`](android/app/build.gradle.kts) | Convex site URL without `/v1/messages` |
| [`SMS_URL`](android/app/build.gradle.kts) | The phone's Tailscale Serve URL |
| [`UssdSession`](android/app/src/main/java/dev/kaiforward/app/MessagesViewModel.kt) | Relay's HTTPS URL (include `:9443` for the Tailscale example) |

Install JDK 17 or newer and Android SDK Platform 36. Set `ANDROID_HOME` to
the SDK directory. Connect your Android phone with USB debugging enabled.

```sh
cd android
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
cd ..
```

When KaiForward prompts for an app token, paste the value of `KAIFORWARD_READ_TOKEN`.

See the [Android guide](android/README.md) for push notifications and signed
releases with automatic update downloads.

## 5. Change settings over ADB or HTTP

To change individual settings, put only the fields you want to update in
`data/settings.json` and apply the file over ADB.

```sh
python3 -m scripts.settings_native set data/settings.json
python3 -m scripts.settings_native get
```

Omitted fields keep their current values. To clear a field, set it to an
empty string (`""`).

| Field | Value | Effect of an empty string |
| --- | --- | --- |
| `ssid` | Wi-Fi network name | Clears the saved network |
| `password` | Wi-Fi password | Selects an open network |
| `url` | SMS receiver URL (`https://…/v1/messages`) | Disables SMS forwarding |
| `token` | Upload and relay token (`KAIFORWARD_TOKEN`) | Disables SMS forwarding and prevents relay authentication |
| `relay_url` | [Call relay server](call-relay/README.md) (`tls://host[:port]`) | Disables the call relay |
| `app_token` | Android app token (`KAIFORWARD_READ_TOKEN`) | Disables direct SMS access on the phone |

Read and update responses hide credentials and report `password_set`,
`token_set` and `app_token_set` instead. To select a phone, add
`--serial <serial>` before `get`, `set` or `key`.

The phone also serves `GET /v1/settings`, `PATCH /v1/settings`, and a read-only
`GET /v1/status` (battery, Wi-Fi, SIMs, calls, and SMS queues) on port 8768.
All require a separate settings access key. Retrieve it over root ADB, then
forward the HTTP port to your PC:

```sh
umask 077
python3 -m scripts.settings_native key | sed 's/^/Authorization: Bearer /' > settings-http.header
adb forward tcp:8768 tcp:8768
curl -H @settings-http.header http://127.0.0.1:8768/v1/settings
curl -X PATCH -H @settings-http.header -H 'Content-Type: application/json' \
  --data-binary @data/settings.json http://127.0.0.1:8768/v1/settings
curl -H @settings-http.header http://127.0.0.1:8768/v1/status
```

For direct Wi-Fi access, replace `127.0.0.1` with the phone's IP. HTTP is
unencrypted; use the USB forward or a trusted network. Changes persist across
reboot and request Wi-Fi reload and upload sync automatically. Changing Wi-Fi
can disconnect a direct HTTP session. Initial HTTPS receiver certificates
still use `scripts.configure_native --ca`; see the
[firmware settings reference](firmware/README.md#settings-api).

### 5.1 HTTP access key

The phone generates the key itself the first time the SMS service starts: 32
random bytes saved as 64 hex characters in `/data/kaiforward/settings.key`. It
persists across reboot and runtime updates and is independent of the receiver
token. Print it with `python3 -m scripts.settings_native key`, then send it as
`Authorization: Bearer <key>`.

To rotate it, stop the service before removing the file, since the running
service only reads the key at startup:

```sh
adb shell stop kaiforward-sms
adb shell rm /data/kaiforward/settings.key
adb shell start kaiforward-sms
umask 077
python3 -m scripts.settings_native key | sed 's/^/Authorization: Bearer /' > settings-http.header
```

The old key stops working once the service restarts.

## 6. Update native code over ADB or SSH

You can update the UI, SMS service, Wi-Fi scripts and call relay without
reflashing. Kernel, module and ramdisk changes still require new images.

With the phone connected over USB, check compatibility before installing.

```sh
python3 -m scripts.update_native --check
python3 -m scripts.update_native --build
```

For remote updates, replace `nokia8110` with the phone's address or SSH
alias. Verify its host key and confirm you can log in as root using your
SSH key.

```sh
python3 -m scripts.update_native --ssh nokia8110 --check
python3 -m scripts.update_native --ssh nokia8110 --build
```

The update runs on the phone while Wi-Fi and Tailscale restart. Calls are
interrupted. The SSH client waits up to five minutes for the phone to return.
If it times out, use the printed run ID to check the result before retrying.

```sh
python3 -m scripts.update_native --ssh nokia8110 --status RUN_ID
```

With either method, replace `--build` with `--runtime dist/native-runtime` to
install an existing build. Add `--relay-runtime dist/native-call-relay` to
include a rebuilt call helper. Use `--serial SERIAL` to select a USB device.

The updater verifies the files, saves the previous runtime and prints a
rollback command on success. Settings and stored SMS remain in `/data`.
See the [firmware guide](firmware/README.md#update-over-adb-or-ssh) for recovery instructions.

## 7. License

KaiForward is licensed under the MIT License; see `LICENSE`. The third-party
files in `scripts/recovery/` keep their own licenses, described in
`scripts/recovery/README.md`. Firmware components retain the licenses described
in [`firmware/README.md`](firmware/README.md), including the GPL kernel patch
and the embedded font license.
