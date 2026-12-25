# KaiForward for Android

Use the Android app to read forwarded SMSes, send texts through either SIM
and use USSD. It runs on Android 8.0 or newer. The app uses Kotlin and
Jetpack Compose. Start command examples from the repository root unless
a step says otherwise.

## Table of contents

- [1. Configure the receiver](#1-configure-the-receiver)
- [2. Build and install](#2-build-and-install)
  - [2.1 Set the server addresses](#21-set-the-server-addresses)
  - [2.2 Install a debug build](#22-install-a-debug-build)
  - [2.3 Signed release APK](#23-signed-release-apk)
- [3. Read and manage messages](#3-read-and-manage-messages)
  - [3.1 Inbox and history](#31-inbox-and-history)
  - [3.2 Search](#32-search)
  - [3.3 Read status and blocking](#33-read-status-and-blocking)
- [4. Send SMS](#4-send-sms)
  - [4.1 Recover an interrupted send](#41-recover-an-interrupted-send)
- [5. USSD over the call relay](#5-ussd-over-the-call-relay)
- [6. New message push notifications](#6-new-message-push-notifications)
  - [6.1 Notification behavior](#61-notification-behavior)
  - [6.2 Verify delivery](#62-verify-delivery)
- [7. In-app updates](#7-in-app-updates)
  - [7.1 Update authentication](#71-update-authentication)
- [8. Publish signed updates](#8-publish-signed-updates)
  - [8.1 First-time hosting setup](#81-first-time-hosting-setup)
  - [8.2 Subdomain hosting and legacy compatibility](#82-subdomain-hosting-and-legacy-compatibility)
  - [8.3 Publish subsequent versions](#83-publish-subsequent-versions)
  - [8.4 Rotate the app token](#84-rotate-the-app-token)
- [9. Troubleshooting](#9-troubleshooting)
- [10. Verification](#10-verification)
  - [10.1 Device checks](#101-device-checks)

<a name="configure-the-receiver"></a>

## 1. Configure the receiver

Follow the [Convex guide](../receiver/README.md) to deploy the receiver
and set both credentials. On the phone running KaiForward firmware, set
`app_token` to the value of `KAIFORWARD_READ_TOKEN`. Keep `KAIFORWARD_TOKEN`
on the upload and relay side.

| Feature | Connection | What to configure |
| --- | --- | --- |
| Inbox, history and search | Android to Convex over HTTPS | Deployment site and read token |
| Send SMS | Android to the phone over HTTPS | [Direct SMS API](../firmware/README.md#direct-sms-api) and matching app token |
| USSD | Android to the [relay](../call-relay/README.md#browser-access) over a secure WebSocket | Relay origin and network access |
| Push notifications | Convex to Firebase to Android | Optional Firebase project and device registration |
| Release updates | Android to the update host | Trusted HTTPS hosts and matching download credentials |

A single read token gives access to all SMSes in that deployment. Give it
only to trusted users. The current APK stores server addresses at build time
and asks for the token at runtime.

<a name="build-and-install"></a>

## 2. Build and install

Use JDK 17 or newer (tested with 21) and Android SDK Platform 36. Open
`android/` in Android Studio or set `ANDROID_HOME`. Alternatively, set
`sdk.dir=/path/to/Android/Sdk` in an untracked `android/local.properties`.
The wrapper downloads Gradle 8.13.

### 2.1 Set the server addresses

Replace the example origins before building for another installation.

| Source | Value |
| --- | --- |
| [`RECEIVER_URL`](app/build.gradle.kts) | `https://YOUR-DEPLOYMENT.convex.site` without `/v1/messages` |
| [`SMS_URL`](app/build.gradle.kts) | HTTPS origin from Tailscale Serve on the phone |
| [`UssdSession`](app/src/main/java/dev/kaiforward/app/MessagesViewModel.kt) | Relay HTTPS origin including the port, for example `https://SERVER.TAILNET.ts.net:9443` |

> **Before using your own token**, review the update hosts. The updater
> sends the saved app token as an HTTP Basic password to the configured
> update service. Changing the three addresses above leaves the project's
> update hosts in place. For a separate deployment, configure your own
> trusted hosts and fallback or disable update requests in your build.
> See [update authentication](#71-update-authentication).

### 2.2 Install a debug build

Connect the Android phone with USB debugging enabled. If several devices
are connected, use `adb -s SERIAL install ...` to choose the Android phone.

```sh
cd android
./gradlew assembleDebug testDebugUnitTest lintDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Open KaiForward, paste the value of `KAIFORWARD_READ_TOKEN` into
**App access token** and tap **Save**. The app stores it in
app-private storage. If the receiver rejects the credential, use the prompt
to replace it. Check connectivity and the deployment URL if the prompt returns.

<a name="signed-release-apk"></a>

### 2.3 Signed release APK

Keep the PKCS12 keystore and `signing.properties` in `data/android-release/`
outside version control. Restrict access to your account and back up the
directory privately. Subsequent updates require the same signing key.
The release build fails if signing configuration is missing.

If you already distribute a signed APK, use its existing keystore. For a
new application signing key, run the following once. Save the password when
prompted and keep the private key off the phone.

```sh
umask 077
mkdir -p data/android-release
keytool -genkeypair -storetype PKCS12 -keyalg RSA -keysize 3072 \
  -validity 10000 -alias kaiforward \
  -keystore data/android-release/kaiforward-release.p12
```

Create `data/android-release/signing.properties`. For the example above,
use `kaiforward` for the alias and the keystore password for both passwords.

```properties
storeFile=../data/android-release/kaiforward-release.p12
storePassword=YOUR_STORE_PASSWORD
keyAlias=YOUR_KEY_ALIAS
keyPassword=YOUR_KEY_PASSWORD
```

Gradle resolves `storeFile` relative to `android/`. Build and install from
the repository root. If you have a debug installation, uninstall it before
installing the signed APK. This clears local settings and read status.
Messages in Convex remain available.

```sh
cd android
./gradlew assembleRelease testReleaseUnitTest lintRelease
adb install -r app/build/outputs/apk/release/app-release.apk
```

The release build disables debugging and shrinks code and resources. The APK
contains neither the signing key nor the upload or app tokens. Keep the keystore and passwords out of shared APK directories.

<a name="open-and-view"></a>

## 3. Read and manage messages

Allow Contacts if you want to see names from this Android phone's address
book. Without permission, you can still use the app with numbers and sender IDs.

### 3.1 Inbox and history

| View | Data source | Load another page |
| --- | --- | --- |
| Inbox | `GET /v1/conversations` | Scroll down or tap **Load more conversations** |
| Conversation | `POST /v1/messages/thread` | Scroll to the oldest message or tap **Load older messages** |
| Search | `POST /v1/messages/search` | Scroll down or tap **Load more results** |

Each view has its own cursor and retry state. Pages contain up to 25 items.
Reaching the end requests one page. If a request fails, use the retry control
for that page. Pull down to refresh the inbox or an open conversation from
the newest page. The viewer doesn't poll for history in the background.

Incoming messages group by sender and outgoing messages by recipient.
Open a conversation to see message direction, timestamps and the SIM when
known. Long-press text to select and copy it.

<a name="paginated-server-search"></a>

### 3.2 Search

Tap the search icon in **Messages**. After a 350 ms pause, the app sends
the query in an HTTPS request body. Convex searches the entire indexed
history by word or prefix, including sender IDs and numbers. Results appear
in relevance order. Changing the query cancels the last request and discards
stale responses.

Open a result to load the conversation through the matching SMS and jump to
it. Going back preserves the query and loaded pages. Closing search restores
the inbox. Contact-name shortcuts use loaded conversations and local contacts.

### 3.3 Read status and blocking

The first successful sync marks existing history as read, including pages
you load later. New incoming SMSes appear in bold with a dot. Opening the
conversation from the inbox, search or a notification marks it read. Sent
messages are always read. Notifications also offer **Mark as read**.

Choose **More options → Block number** in a conversation. Blocked messages
stay searchable but are marked read, hidden from the inbox and silenced on
this device. Choose **More options → Blocked numbers** in the inbox to unblock.

Convex supplies arrival times and sync timestamps. Read status stays on this
device across app restarts and upgrades. Clearing app data resets it.
The viewer fetches message bodies again after a process restart. Android
`PhoneLookup` resolves contacts locally and names refresh when the app
resumes. App backups and cleartext network traffic are disabled.

<a name="send-sms"></a>

## 4. Send SMS

Keep both phones online in the same tailnet. The app connects to `SMS_URL`
at launch. If the connection fails, check the [direct SMS configuration](../firmware/README.md#direct-sms-api)
and tap **Reconnect SMS** in the inbox or composer.

In a conversation, type a reply, tap **Send SMS**, then choose the SIM to send from.
The chooser marks the SIM that received the latest incoming message when known.
Senders without a valid SMS number show a notice in place of the reply field.

To start a new message, tap **New SMS** at the bottom right of the inbox.
The floating button shrinks to its chat icon after scrolling down and expands again near the top.
Search your device contacts by name or number, or enter a number directly.
Choose a number to open its existing history or an empty conversation. Type the
message, tap **Send SMS**, and choose the SIM. Recipients must have 3–20 digits
with an optional leading `+`. Spaces, parentheses, and hyphens are removed.
The composer counts GSM septets or UTF-16 units and prevents messages exceeding
the single-segment limit (160 GSM septets or 70 UTF-16 units).

| Status | Meaning |
| --- | --- |
| Queued | The phone accepted the job and is waiting for the SIM to register. |
| Sending | The modem is processing the request. |
| Sent | The modem accepted the SMS. Delivery to the recipient is unconfirmed. |
| Failed | The phone reported a send failure. |
| Uncertain | The outcome is unknown. Check with the recipient before sending again. |

Sent SMSes upload to Convex. The app refreshes history when it sees **Sent**.
If the upload hasn't arrived yet, pull down to refresh again.

### 4.1 Recover an interrupted send

Before submission, the app saves a random request ID and SIM locally, without
recipient or message text. The phone saves the request ID and outbox job in
one transaction. Reusing an ID with the same payload returns that job. Changing
the payload with that ID is rejected. Submission is never retried automatically.
After a lost response or process restart, **Reconnect SMS** checks the saved ID
with a GET request, without submitting another SMS. If the phone has no queued
job for that ID, the app allows an explicit Send tap using the same ID, so a
late original request cannot create a duplicate. If an earlier request already
contains different text or a different SIM, the app keeps the new draft and
checks the earlier job. If the result remains unknown, check with the recipient
before sending again.

While the app is in the foreground, it checks the last job every two seconds
until a terminal status arrives. Checks pause in the background and resume when
the app becomes active. Network failures pause checks until reconnect. An
accepted submission clears the draft. A rejected or unknown submission keeps it.
Draft text stays in memory and clears when the app process exits. Tracking IDs
persist until the tracked job is resolved or app data is cleared.

Android uses the internet connection to submit SMSes. The app requests
optional Contacts and notification permissions. The SIM in the KaiForward
device sends the message and incurs the carrier charge.

<a name="ussd-over-the-call-relay"></a>

## 5. USSD over the call relay

1. Open **Keypad**, enter a carrier code such as `*123#` and tap **Call**.
   Hold **0** for **+**.
2. Choose **SIM 1** or **SIM 2**. Use **Reply** for a menu choice. PIN prompts
   mask your input.
3. Read the final response in the toast or use **End** to cancel. Switching
   back to **Messages** disconnects the app but leaves the carrier session open.

The keypad stays disabled while loading or reconnecting. The app checks
for a response for up to 20 seconds without replaying commands. If the result
is still unknown, reconnect and check the latest response before sending again.

The app opens `/call` on the configured relay over a secure WebSocket.
It sends no SMS credentials and requests no call audio. Restrict access to
trusted devices on the relay network.

<a name="new-message-push-notifications"></a>

## 6. New message push notifications

Register `dev.kaiforward.app` in your Firebase project. Save the downloaded
client configuration as `android/app/google-services.json` (ignored by Git).
Rebuild the APK after adding it. Without this file, push is disabled.

In Firebase **Project settings → Cloud Messaging**, ensure **Firebase Cloud
Messaging API (V1)** is enabled. In **Project settings → Service accounts**,
generate a private service-account JSON key for the same project. The account
must have permission to send FCM messages (`cloudmessaging.messages.create`,
provided by the Firebase Cloud Messaging API Admin role). Store the JSON
privately outside tracked files, for example `data/firebase-service-account.json`.
This private key belongs only in Convex. Never put it in the Android app.

Upload the entire JSON file as a Convex variable and deploy the receiver.

```sh
cd receiver
npx convex env set --prod FIREBASE_SERVICE_ACCOUNT_JSON --from-file ../data/firebase-service-account.json
npx convex deploy
```

For a development deployment, omit `--prod` and use `npx convex dev --once`.
Keep the existing upload and read tokens. The Firebase Android configuration and
service account must refer to the same Firebase project. No firmware changes,
Firebase database, Analytics setup, or Play Store release are required.

Build and install the APK using the commands above, open it once while online,
and allow notifications when prompted on Android 13+. Registration is automatic
and retries network failures using WorkManager. Devices need Google Play services.
If permission was declined, enable **Settings → Apps → KaiForward → Notifications**.
Optional Contacts permission resolves sender names locally for notifications.

### 6.1 Notification behavior

Newly stored incoming messages trigger a high-priority FCM data message. The app
shows a forwarding-envelope icon, sender/contact name, SIM number (when known),
and expandable SMS text. Tapping opens the matching
conversation and message. The preview is limited to 700 Unicode code points.
The conversation contains the full message. Each message gets its own
notification, even within a conversation. Sender and
preview text pass through Firebase.
Contacts remain local. Lock-screen previews follow Android's private-notification
and user settings. **Mark as read** dismisses alerts and marks the conversation
read locally through the selected message without opening the app. Later arrivals
remain unread. Deploy the updated receiver to include SIM and server arrival time
in push payloads. Alerts from older receivers omit the quick action because they
lack a safe read cutoff. There is no inline reply action.

Upload replays, sent messages, and migrations do not notify. A newly uploaded
message from an older phone backlog does notify. Failed uploads never notify.
Push failures do not block SMS storage. Convex retries temporary delivery errors
up to four times. The app suppresses duplicate delivery for its 100 most recent alerts.
Expired Firebase tokens are removed, and registrations unused for 60 days are
pruned during fanout. Opening the app renews registration. Rotating the read
token stops delivery to old registrations. Open the app with the new token
to register again.

### 6.2 Verify delivery

To verify delivery, open the installed app online, allow notifications, put it in
the background, and send a real SMS to the phone. Check the sender/text alert and
that tapping it opens the conversation. Also test with the Android screen locked,
with Contacts denied, and with notifications denied. Force-stopping the Android
app blocks FCM delivery until the app is opened again. Check Convex function logs
for configuration/delivery errors if messages arrive in the inbox without alerts.

Official setup: [Firebase Android setup](https://firebase.google.com/docs/android/setup)
and [FCM Android setup](https://firebase.google.com/docs/cloud-messaging/android/get-started).

<a name="in-app-updates"></a>

## 7. In-app updates

Install a signed release from version 0.7.0 or later to enable in-app updates.
Afterwards, the app checks when it enters the foreground, at most once every
six hours. **More options → Check for updates** checks immediately in the
background without opening a dialog. If there is no newer version, a short
**You’re up to date** toast appears. Manual check failures also use a toast.
Automatic check failures stay quiet.

When a newer compatible release is found, the app downloads it automatically
when its active internet connection uses Wi-Fi. On mobile data, it waits for
Wi-Fi and starts without another tap when Wi-Fi becomes available. There are
no checking, update-available, or download-progress dialogs. Downloads are bound
to the selected Wi-Fi connection and stop if that connection is lost or changes.
Interrupted transfers restart on the next Wi-Fi connection or update check.
The existing VPN connection is respected, including Wi-Fi-backed Tailscale.

The app verifies the APK's size, SHA-256, package name, version, minimum Android
version, and signing certificate. Only then does **Install KaiForward …?** appear,
with **Install** and **Later** actions. Android may first ask you to allow
KaiForward to install apps. Returning from that setting continues installation
if permission was granted. Android's own installation confirmation remains.
The APK is verified again before opening the installer.

Completed downloads and release metadata survive app restarts. A previously
verified download can be offered even while offline. **Later** dismisses the
prompt for the current app session. A manual check can reopen it. Cancelling
Android's installer keeps the downloaded update available for another attempt.
Checks and downloads run asynchronously while the app's process is alive. There
is no periodic background worker. If Android stops the process, opening the app
resumes the flow. Message read status and other app data survive an update.
Debug builds cannot install a release update because their signing certificates
differ.

<a name="update-authentication"></a>

### 7.1 Update authentication

The updater uses HTTPS on port 443. It sends HTTP Basic credentials with
username `kaiforward` and the saved app token. The shipped hosting scripts
configure Nginx to require authentication for the manifest and APKs.

| Endpoint | Use |
| --- | --- |
| `https://kaiforward.permafrost06.com/updates/latest.json` | Default since 0.7.1 |
| `https://permafrost06.com/kaiforward/updates/latest.json` | Original 0.7.0 endpoint and fallback on primary DNS failure |

Redirects must stay on the two trusted hosts. For a fork, review the Gradle
`kaiforwardUpdateUrl` check, the [runtime host list](app/src/main/java/dev/kaiforward/app/AppUpdate.kt)
and the [request and fallback code](app/src/main/java/dev/kaiforward/app/AppUpdateViewModel.kt).
The Gradle property alone cannot add a host.

## 8. Publish signed updates

These commands target the project's Nginx deployment. Skip this section
when installing an APK locally. Replace `USER@HOST` with the deployment
account. The scripts assume the domains and paths below.

The publisher needs the Android SDK build tools, `keytool` and OpenSSL.
The APK must be at most 100 MiB.
Set `KAIFORWARD_READ_TOKEN=YOUR_APP_TOKEN` in the private file
`data/android-viewer.env`. The publisher uses this to generate `auth.htpasswd`.
Gradle does not read it into the APK.

<a name="first-time-hosting-setup"></a>

### 8.1 First-time hosting setup

Build the release and stage its files outside the web root.

```sh
cd android
./gradlew assembleRelease testReleaseUnitTest lintRelease
cd ..
python3 -m scripts.publish_android_update \
  --base-url https://permafrost06.com/kaiforward/updates/ \
  --notes 'Adds in-app updates.' --stage-host USER@HOST
```

This bootstraps the legacy path on the existing domain. Run the subdomain
migration below afterwards. The publisher defaults to the subdomain for future
releases.

The publisher reads APK metadata, verifies the signature against the configured
release key, and writes an ignored bundle to `dist/android-update/`. The staged
bundle is in the deployment user's private `~/kaiforward-update-staging/`, outside
the web root. Review the staged `nginx-location.conf` and `install-host.py`,
then activate the host once with administrator access.

```sh
ssh -t USER@HOST sudo python3 kaiforward-update-staging/install-host.py
```

The installer serves files from `/srv/kaiforward-updates/public/`, installs a
password file outside that public directory, and adds one include to the existing
HTTPS site's `/etc/nginx/sites-available/permafrost06.com`. It backs up that site
configuration, runs `nginx -t`, and reloads Nginx. A configuration failure restores
the original file. The site's existing routes keep their configuration.

Check that unauthenticated requests to the manifest **and the APK** return 401,
then use the app's manual update check to verify authenticated access. Avoid
putting the password in command-line arguments, URLs, shell history, or logs.

<a name="subdomain-hosting-and-legacy-compatibility"></a>

### 8.2 Subdomain hosting and legacy compatibility

The updater's primary endpoint is now
`https://kaiforward.permafrost06.com/updates/latest.json`. To migrate an
initialized legacy host, add DNS for `kaiforward.permafrost06.com` pointing to
the same server. Stage the migration script and run it once with sudo.

```sh
scp scripts/migrate_android_update_host.py \
  USER@HOST:kaiforward-update-staging/migrate-subdomain.py
ssh -t USER@HOST sudo python3 kaiforward-update-staging/migrate-subdomain.py
```

The migration obtains a Let's Encrypt certificate using the server's existing
Certbot account and an HTTP webroot challenge. It adds a dedicated Nginx site
with the same authenticated files at `/updates/`, preserves the challenge path
for renewal, and installs a deploy hook to reload Nginx after certificate renewal.
The old URL continues to serve the same authenticated files directly. This
allows old installations to update even when their DNS resolver still caches a
negative answer for the newly created subdomain. Certificate or configuration
failures restore the old route and site configuration. Existing
unmanaged subdomain configurations are preserved and require manual integration.

Version 0.7.1 and later default directly to the subdomain. Keep the old domain's
certificate and compatibility route working for version 0.7.0 installations.
After DNS caches have cleared, the migration script can be rerun with
`--redirect-legacy` to use permanent redirects instead, preserving manifest and
APK filenames. Version 0.7.0 supports those redirects, but a stale negative DNS
answer for the new hostname will prevent it from following them. Both endpoints use the
same release files and credentials.
No message data or receiver configuration changes. Subsequent releases still use
`--deploy-host` without sudo.

<a name="publish-subsequent-versions"></a>

### 8.3 Publish subsequent versions

Increase `versionCode` and `versionName` in `app/build.gradle.kts`, build with
the same release signing key, then publish the new APK.

```sh
python3 -m scripts.publish_android_update \
  --notes 'Describe what changed.' --deploy-host USER@HOST
```

The publisher uploads the APK to a temporary filename, checks its hash remotely,
then publishes it before atomically replacing `latest.json`. A host-side lock
serializes publication. Downgrades and different APKs reusing an existing
`versionCode` are rejected. Earlier APKs remain available so a client that already
fetched a manifest can finish downloading. Future releases need no Nginx reload.

### 8.4 Rotate the app token

Update `KAIFORWARD_READ_TOKEN` in Convex and `data/android-viewer.env`,
`app_token` on the phone and the update server's `auth.htpasswd` together.
The normal `--deploy-host` operation publishes the APK and manifest only.
Replace the password file separately, preserving Nginx read access. Enter
the new value in the app and check message access, push registration and
manual updates. Older builds with embedded credentials need a current APK.

## 9. Troubleshooting

| Symptom | What to check |
| --- | --- |
| Token prompt keeps returning | Verify the Convex origin and the read token for that deployment. |
| Inbox works but sending fails | Check `SMS_URL`, the phone's network access and its `app_token`. |
| SMS works but the keypad cannot connect | Verify the relay URL, port, allowed hostname and phone connection. |
| Messages arrive without notifications | Check Google Play services, notification permission and Firebase project configuration. |
| Update access denied | Check the Nginx credentials separately from the receiver. |
| Android rejects the APK | Compare signing certificates and version codes with the installed build. |

<a name="verification"></a>

## 10. Verification

From the repository root, install the receiver dependencies and run both suites.

```sh
cd receiver
npm ci
npm test
npm run typecheck
cd ../android
./gradlew testDebugUnitTest lintDebug assembleDebug
```

Receiver tests exercise read authorization, credential separation, pagination,
indexed search, cursor/query binding, search backfill, empty history, cursor
limits, and existing upload/replay behavior. Android unit
tests cover conversation grouping, ordering, deduplication, and URL/token
validation, search debounce/cancellation, stale responses, separate pagination,
and failed-page retries. SMS tests cover GSM/Unicode limits, recipient validation,
one submission per tap sequence, status updates, timeout uncertainty, and stale
responses after reconnect. On a device, also check denied/revoked Contacts access, name lookup
with international numbers, reconnect after restart, offline retry, older
history, dark mode, and long/Unicode SMSes.

### 10.1 Device checks

An opt-in live-device check is included in `src/androidTest`. Build it with
`./gradlew assembleDebugAndroidTest` and install the test APK from
`app/build/outputs/apk/androidTest/debug/`. Its instrumentation runner is
`dev.kaiforward.app.test/dev.kaiforward.app.DeviceSmokeRunner`. It accepts
`receiver_url` and `read_token` instrumentation arguments. The check reads two
history pages, resolves available contact names, and launches the app. It reports counts without
logging message contents, contact names, or credentials. Without both arguments
it skips live access. Keep credential arguments out of shell history.

The same runner accepts `-e search_pagination true` or `-e thread_pagination true`
for synthetic UI regression checks with no credentials: idle views must make
zero requests, each history/retry tap must request exactly one page, failed
pages must wait for retry, and an exhausted cursor must show the completion
label. Each check restores the normal app screen afterward.

For a device-only read-status demo, a test APK signed with the same certificate
can run `-e seed_unread_top 3` to seed three recent incoming conversations as
unread locally. `-e verify_read_status true` checks the visible unread rows,
opens one, and verifies its read cutoff was saved. These are instrumentation
options only. They add no controls or receiver mutations to the shipped app.

Run the instrumentation runner with `-e notifications true` (notification permission
required) to check that same-sender and different-sender alerts coexist, tap and
mark-read actions stay distinct, duplicate pushes are suppressed, and marking an
older alert read preserves newer and unrelated alerts. This uses synthetic
notifications and does not contact the receiver.
