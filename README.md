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

## Why I built it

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
incoming SMSes to a web service. I use the Android app for texts and USSD
and a web app for calls.

## How I got two-way call audio working

The Nokia could already capture the other person's voice and send it to my
browser through the [call relay](call-relay/README.md). The tricky part was
getting audio from my browser's microphone back into the cellular call.

The Qualcomm voice driver in the Nokia's Linux kernel
[was patched](firmware/kernel/kaiforward_incall_playback.h) to support two
voice sessions its in-call playback code previously skipped, `VoiceMMode1`
and `VoiceMMode2`. Each session was mapped to its corresponding playback port
so the relay can feed my voice directly into the active call on either SIM.

## Why KaiForward?

The Nokia 8110 4G originally ran KaiOS. I took GerdaOS, a stripped-down
version of KaiOS, and modified it further. That's where the “Kai” comes
from. It forwards calls and texts, so “KaiForward.”

Also, I'm not very good at names.

## Build the firmware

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

## Root access

Connect the Nokia over USB with debugging enabled (`*#*#33284#*#*`) and check
that it appears in `adb devices`.

On stock KaiOS, you need temporary root access to read the
partitions for the backup. If you're already running Gerda with root ADB,
skip ahead to [the backup](#back-up-the-phone).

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

## Back up the phone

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

## Flash firmware from recovery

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

### Install the custom firmware

1. Copy the contents of `dist/native/` into a `kaiforward/` folder at the root
   of the microSD card.
2. Power off the Nokia and make sure the microSD card is in the phone.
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

## Set up Wi-Fi

With the Nokia connected over USB, create a private `data/settings.json`
on your PC. The `data/` directory is ignored by Git.

```json
{"ssid":"Your Wi-Fi","password":"your-password"}
```

Apply the settings over ADB and check the saved network name.

```sh
python3 -m scripts.settings_native set data/settings.json
python3 -m scripts.settings_native get
```

## Install Tailscale and SSH

With Wi-Fi working and the Nokia connected over USB with root ADB, install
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
the Nokia after both installations to load the new startup services.

SSH should now work over both Wi-Fi and Tailscale. Use the Nokia's local
IP address or its Tailscale domain name in place of these examples.

```sh
ssh root@192.168.1.42
ssh root@nokia8110.example.ts.net
```

For offline installation, service management, USB access and rollback, see
the [Tailscale](firmware/README.md#tailscale-startup) and
[SSH](firmware/README.md#ssh-access) instructions.

## Deploy the SMS receiver on Convex

The Nokia uploads incoming SMSes to [Convex](receiver/README.md). The Android
app reads them from the same deployment. Run `openssl rand -hex 32` twice
to generate two different tokens. Save them in a password manager.

With Node.js and npm installed, run the following commands. Sign in to Convex
when prompted and create or select a project. This example uses a development
deployment.

```sh
cd receiver
npm ci
npx convex dev --once
npx convex env set KAIFORWARD_TOKEN
npx convex env set KAIFORWARD_READ_TOKEN
cd ..
```

Enter the **upload token** at the first token prompt and the **app token** at
the second. Copy the deployment's HTTP Actions URL ending in `.convex.site`.
Open `https://YOUR-DEPLOYMENT.convex.site/health` and check for `{"ok":true}`.

## Connect the Nokia to Convex

Replace the contents of `data/settings.json` with the following fields,
substituting your deployment URL and tokens. The saved Wi-Fi settings stay
in place.

```json
{
  "url": "https://YOUR-DEPLOYMENT.convex.site/v1/messages",
  "token": "YOUR_UPLOAD_TOKEN",
  "app_token": "YOUR_APP_TOKEN"
}
```

```sh
python3 -m scripts.settings_native set data/settings.json
```

Send a test SMS to the Nokia and check the `messages` table in the Convex
dashboard. Keep the upload token private. The Android app only needs the
app token.

## Set up USSD

USSD uses the [call relay](call-relay/README.md). Choose an always-on server
on the same Tailscale network as the Nokia. Enable HTTPS for the tailnet and
restrict relay access to trusted devices. Anyone with access can run USSD
codes and control calls.

On the server, connect the Nokia over USB with root ADB and run these
commands from the repository root using Python 3.11 or newer.

```sh
python3 -m venv data/relay-venv
data/relay-venv/bin/python -m pip install 'websockets>=13'
python3 -m scripts.call_relay
tailscale serve --bg --https=9443 8768
```

The setup script copies the upload token from the Nokia, creates a TLS
certificate and configures the Nokia to connect to the server. Save the
HTTPS URL printed by Tailscale Serve for the Android app.

Start the relay and leave it running. Replace `SERVER.TAILNET.ts.net` with
the hostname from that URL, without the scheme or port.

```sh
data/relay-venv/bin/python call-relay/server.py \
  --token-file data/call-relay-server/token \
  --certificate data/call-relay-server/relay.crt \
  --key data/call-relay-server/relay.key \
  --phone-host "$(tailscale ip -4)" --allow-host SERVER.TAILNET.ts.net
```

## Build and use the Android app

The app sends SMS directly through the Nokia. Connect the Nokia over USB
and check its [Tailscale Serve configuration](firmware/README.md#direct-sms-api).
If port 443 is free, run the second command and save the HTTPS URL it prints.
Otherwise, follow the linked instructions to choose another port.

```sh
adb shell /data/kaiforward/tailscale/tailscale --socket=/data/kaiforward/tailscale/tailscaled.sock serve status
adb shell /data/kaiforward/tailscale/tailscale --socket=/data/kaiforward/tailscale/tailscaled.sock serve --bg 8768
```

Before building, replace the three URLs in the Android source with your own.

| Setting | HTTPS address |
| --- | --- |
| [`RECEIVER_URL`](android/app/build.gradle.kts) | Convex site URL without `/v1/messages` |
| [`SMS_URL`](android/app/build.gradle.kts) | Nokia's Tailscale Serve URL |
| [`UssdSession`](android/app/src/main/java/dev/kaiforward/app/MessagesViewModel.kt) | Relay server's Tailscale Serve URL including `:9443` |

Install JDK 17 or newer and Android SDK Platform 36. Set `ANDROID_HOME` to
the SDK directory. Disconnect the Nokia and connect your Android phone with
USB debugging enabled.

```sh
cd android
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
cd ..
```

1. Connect the Android phone to the same tailnet and open KaiForward.
2. Paste the app token (`KAIFORWARD_READ_TOKEN`). Your test SMS should appear.
3. To reply, open a conversation, type a message, tap **Send SMS** and pick a SIM.
4. For USSD, open **Keypad**, enter a carrier code, tap **Call** and pick a SIM.
   Use **Reply** to navigate menus or **End** to close the session.

To block a number, open the conversation menu and choose **Block number**.
See the [Android guide](android/README.md) for push notifications and signed
releases with automatic update downloads.

## Call forwarding (work in progress)

**Calls still don't work reliably.** To try them, open the relay's HTTPS URL
in a browser and allow microphone access. Choose **Answer** for an incoming
call or enter a number and choose **Call SIM 1** or **Call SIM 2**. Use
**Hang up** to end the call.

## Change settings over ADB or HTTP

To change individual settings, put only the fields you want to update in
`data/settings.json` and apply the file over ADB.

```sh
python3 -m scripts.settings_native set data/settings.json
python3 -m scripts.settings_native get
```

The writable fields are `ssid`, `password`, `url`, `token`, `relay_url` and `app_token`.
`url` is the SMS receiver (`https://…/v1/messages`); `relay_url` is the
[call relay server](call-relay/README.md) (`tls://host[:port]`).
Omitted fields keep their current values. Empty `password` selects an open
network; empty `url` or `token` disables forwarding, and empty `relay_url`
disables the call relay. Reads and update responses
hide credentials and report `password_set` and `token_set` instead. Add
`--serial <serial>` before `get`, `set`, or `key` to select a phone.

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

### HTTP access key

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

## Update native code over ADB or SSH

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

The update runs on the Nokia while Wi-Fi and Tailscale restart. Calls are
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

## License

KaiForward is licensed under the MIT License; see `LICENSE`. The third-party
files in `scripts/recovery/` keep their own licenses, described in
`scripts/recovery/README.md`. Firmware components retain the licenses described
in [`firmware/README.md`](firmware/README.md), including the GPL kernel patch
and the embedded font license.
