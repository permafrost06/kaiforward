# KaiForward

KaiForward lets me use my Bangladeshi numbers from Denmark while my Robi and
Teletalk SIMs stay in a Nokia 8110 4G in Bangladesh. I can send and receive
texts, make and receive calls, and use USSD. That lets me get OTPs, access
mobile banking in Bangladesh, and keep using WhatsApp with my Bangladeshi
number.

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

These steps target the **Nokia 8110 4G (TA-1059)**. Run the commands from the
repository root on an x86-64 PC running Arch Linux. You won't need the phone
until the build is complete. For ARM Linux hosts and other build options, see
the [firmware build instructions](firmware/README.md#build).

Install the build tools and the utilities used for backup and flashing.

```sh
sudo pacman -S --needed base-devel git python curl ca-certificates xz unzip \
  bc cpio gzip e2fsprogs zlib util-linux-libs arm-none-eabi-binutils \
  android-tools openssl openssh
```

The kernel compiler runs on x86-64, but the native builder's default Zig
download is for ARM64. Fetch Zig 0.15.2 for this PC and the pinned SQLite
source, then verify both archives before extracting them.

```sh
(
  set -e
  mkdir -p data/native-build
  cd data/native-build
  curl -fL https://ziglang.org/download/0.15.2/zig-x86_64-linux-0.15.2.tar.xz -o zig-x86_64.tar.xz
  curl -fL https://www.sqlite.org/2025/sqlite-amalgamation-3500400.zip -o sqlite.zip
  echo '02aa270f183da276e5b5920b1dac44a63f1a49e55050ebde3aecc9eb82f93239  zig-x86_64.tar.xz' | sha256sum -c -
  echo '1d3049dd0f830a025a53105fc79fd2ab9431aea99e137809d064d8ee8356b032  sqlite.zip' | sha256sum -c -
  tar -xf zig-x86_64.tar.xz
  unzip -oq sqlite.zip
)
```

Build the patched kernel, Wi-Fi module, native runtime and call relay, then
assemble and validate the images. Start with an empty or absent
`dist/native-images/` directory.

```sh
(
  set -e
  zig="$PWD/data/native-build/zig-x86_64-linux-0.15.2/zig"
  sqlite="$PWD/data/native-build/sqlite-amalgamation-3500400"
  python3 -m firmware.scripts.prepare_sources
  sh firmware/scripts/build_kernel.sh
  python3 -m firmware.scripts.build_native --zig "$zig" --sqlite "$sqlite"
  python3 -m firmware.scripts.build_call_relay --zig "$zig" --sqlite "$sqlite"
  python3 -m firmware.scripts.prepare_call_kernel --objcopy /usr/bin/arm-none-eabi-objcopy
  python3 -m firmware.scripts.build_native_image --output dist/native-images
)
```

Check that `dist/native-images/` contains `boot.img`, `system.img` and
`validation.json`. Keep the phone on stock firmware until you've backed it up.

## Root access

Connect the Nokia over USB with ADB enabled and check that it appears in
`adb devices`. On stock KaiOS, you need temporary root access to read the
partitions for the backup. If you're already running Gerda with root ADB,
skip ahead to [the backup](#back-up-the-phone).

```sh
python3 -m scripts.access
```

Then open **http://127.0.0.1:8767** in the phone's browser and press
**Enable temporary access**. The command returns once the shell answers.

The page (`scripts/access.html`) calls the firmware's `startUniversalCommand`
API, which the browser can reach on this firmware. The root `b2g` system
process runs the command: `busybox telnetd` bound to the phone's loopback
interface. Nothing is installed, and rebooting the phone stops it. The page is
served from the PC through an ADB reverse tunnel; the phone's browser does not
open `file://` addresses. `scripts/root_shell.py` reaches the shell through an
ADB forward from PC port 12323 to phone port 2323.

## Back up the phone

Before rebooting, save a full backup on your PC. Keep it private and retain
the directory path for the next step.

```sh
python3 -m scripts.backup
```

The backup goes into `backups/<serial>-<timestamp>/`. Check that it contains
both `boot.img` and `system.img`. If you only need the two images for the
restore package, use `python3 -m scripts.backup boot system` instead.
Use `--list` to see available partitions or `--resume backups/<dir>` to
continue an interrupted backup.

The backup uses root `adbd` when available, otherwise the temporary root
shell (`--transport` forces either). Through the root shell, the PC listens on
its loopback interface and the phone sends each image to it through an ADB
reverse tunnel, so the phone opens no listening port.

Nothing on the phone is written except a temporary directory in `/dev`
(tmpfs), which is removed afterwards. Each region is read once on the phone;
`tee` feeds the same bytes to the USB stream and to a phone-side SHA-256, and
the PC accepts an image only when that hash and the expected size match its
own. Progress is saved in `manifest.json` after every image, and `--resume`
re-hashes saved images before continuing. A full run ends by checking that
both GPT copies are intact and describe the kernel's partition layout.

Partitions mounted read-write while the phone runs (`userdata`, `cache` and
`persist` on stock firmware) are copied live and marked `live` in the manifest.
Each live ext4 image is checked by replaying its journal and running
`e2fsck -fy` on a disposable reflink copy; the stored image is never modified.
Stale free-space counters are expected in live copies, and this phone's
formatter leaves the inode bitmap padding unset; both are treated as harmless.
The RPMB area cannot be read and is not included.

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

Copy the contents of `dist/native/` into a `kaiforward` folder on the card, or
add `--push` to copy them over ADB and check their hashes on the phone.
`--push` creates `kaiforward/` if needed. If the card is not mounted, as on
custom firmware, it mounts the card on a temporary directory (this needs root
`adbd`) and unmounts it afterwards.

To install, power off the phone and hold **D-pad Up** while pressing **Power**
to enter recovery. Choose **Apply update from SD card**, then
`kaiforward/native.zip`. When it finishes, choose **Reboot system now**. To go
back to stock, install `kaiforward/native-restore.zip` the same way. Recovery
writes a log to the package's image folder on the card, such as
`kaiforward/native/flash.log`.

The package refuses to write anything unless all of these hold:

- every image matches the hash and size recorded in the package,
- every target partition has the same size as its image and is not mounted.

After writing each partition, the package drops the page cache and checks the
partition's readback hash. It never writes recovery, radio, bootloader or data
partitions, and does not wipe data.

Stock recovery only accepts packages signed with the AOSP test key. The
recovery updater, busybox and test key are in `scripts/recovery/`, which
records where each comes from, its license and its source; the flasher does
not run without them. Signing uses `openssl`, and its output is byte-identical
to AOSP `signapk -w`, so Java is not needed.

## Change settings over ADB or HTTP

After the Nokia reboots, reconnect over USB. The custom firmware runs ADB
as root, so you can skip the temporary access step from now on.

Create a private `settings.json` on your PC with your Wi-Fi details. To enable
SMS forwarding, [set up the Convex receiver](receiver/README.md) and add its
`/v1/messages` URL and upload token as `url` and `token`. You can also add
these later.

```json
{"ssid":"Your Wi-Fi","password":"your-password"}
```

Apply the file and check the saved settings.

```sh
python3 -m scripts.settings_native set settings.json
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
  --data-binary @settings.json http://127.0.0.1:8768/v1/settings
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

## Install Tailscale and SSH

With Wi-Fi working and the Nokia connected over USB with root ADB, install
Tailscale and open the login link it prints on your PC.

```sh
python3 -m scripts.tailscale install
python3 -m scripts.tailscale status
```

Install key-only root SSH using your Ed25519 public key and the Zig compiler
from the firmware build. Host keys persist across reboots.

```sh
python3 -m scripts.ssh install --public-key ~/.ssh/id_ed25519.pub \
  --zig "$PWD/data/native-build/zig-x86_64-linux-0.15.2/zig"
```

Both installers save verified boot backups and print rollback instructions.
Neither reboots the phone. If either installer changed the boot image, restart
the Nokia after both installations to load the new startup services.

Replace `PHONE_IP` with the Nokia's Tailscale or local Wi-Fi address.

```sh
ssh root@PHONE_IP
```

For offline installation, service management, USB access and rollback, see
the [Tailscale](firmware/README.md#tailscale-startup) and
[SSH](firmware/README.md#ssh-access) instructions.

## Call relay server

Browser call control and USSD codes run on a separate server reachable over
Tailscale. Android SMS sending connects directly to the Nokia
([setup](firmware/README.md#direct-sms-api)). On that server, with the phone on root ADB, prepare its private
token and certificate and point the phone at it:

```sh
python3 -m scripts.call_relay
```

See [`call-relay/`](call-relay/README.md) for running the server.

## Android SMS app

The [Android app](android/) is built with Jetpack Compose. It displays SMSes
forwarded from the Nokia through the Convex receiver and lets you send texts,
send USSD requests and read the responses. It supports number blocking and
push notifications, and automatically downloads in-app updates over Wi-Fi.
See the [Android setup instructions](android/README.md) to build the APK and
configure authenticated read access.

## Update native code over ADB

For later UI, SMS, Wi-Fi and call relay changes, you can update the native
runtime without reflashing. Kernel, module and ramdisk changes still require
new images. Connect over USB and check compatibility first.

```sh
python3 -m scripts.update_native --check
```

Rebuild and install with the dependencies from [the first step](#build-the-firmware).

```sh
python3 -m scripts.update_native --build \
  --zig data/native-build/zig-x86_64-linux-0.15.2/zig \
  --sqlite data/native-build/sqlite-amalgamation-3500400
```

To install an existing build, replace `--build`, `--zig` and `--sqlite` with
`--runtime dist/native-runtime`. Add `--serial <serial>` when multiple phones
are connected, or `--relay-runtime dist/native-call-relay` to include a rebuilt
call helper.

The updater verifies build and transfer hashes, saves the previous files,
replaces the native runtime on `/system`, and restarts the native services.
Updates persist across reboot; settings and stored SMS remain in `/data`.
The updater requires ADB. It stops Wi-Fi and Tailscale during installation,
so an SSH connection would drop. Calls are also interrupted. Each successful
update prints a rollback command. See the [firmware instructions](firmware/README.md#update-over-adb)
for the recovery procedure and which changes still need images.

## License

KaiForward is licensed under the MIT License; see `LICENSE`. The third-party
files in `scripts/recovery/` keep their own licenses, described in
`scripts/recovery/README.md`. Firmware components retain the licenses described
in [`firmware/README.md`](firmware/README.md), including the GPL kernel patch
and the embedded font license.
