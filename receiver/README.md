# KaiForward Convex receiver

The phone uploads sent and received SMSes to Convex. The Android app reads
them from the same deployment. You can still browse stored messages when the
phone is offline. Sending a new SMS uses the [phone's API](../firmware/README.md#direct-sms-api).

## Table of contents

- [1. Deploy the receiver](#1-deploy-the-receiver)
  - [1.1 Development](#11-development)
  - [1.2 Production](#12-production)
  - [1.3 Connect the phone and app](#13-connect-the-phone-and-app)
- [2. Upload SMSes](#2-upload-smses)
- [3. Read and search messages](#3-read-and-search-messages)
  - [3.1 Paginated conversation history](#31-paginated-conversation-history)
  - [3.2 Conversation inbox](#32-conversation-inbox)
  - [3.3 Search](#33-search)
- [4. Index existing messages](#4-index-existing-messages)
- [5. Android push delivery](#5-android-push-delivery)
- [6. Diagnose requests and run tests](#6-diagnose-requests-and-run-tests)

## 1. Deploy the receiver

Run the commands in this guide from `receiver/` with Node.js and npm installed.
For a new deployment, run `openssl rand -hex 32` twice. Keep the two values
separate and enter them at the corresponding prompts.

| Convex variable | Phone setting | Used by |
| --- | --- | --- |
| `KAIFORWARD_TOKEN` | `token` | Firmware uploads and phone authentication to the call relay |
| `KAIFORWARD_READ_TOKEN` | `app_token` | Android message reads, push registration and direct SMS sending |

### 1.1 Development

```sh
npm ci
npx convex dev --once
npx convex env set KAIFORWARD_TOKEN
npx convex env set KAIFORWARD_READ_TOKEN
```

Sign in and select a project when prompted. On an existing deployment,
keep the current values unless you intend to rotate the credentials.

### 1.2 Production

Run `npm ci` if you skipped development setup. Deploy the functions and set
both variables in production.

```sh
npx convex deploy
npx convex env set --prod KAIFORWARD_TOKEN
npx convex env set --prod KAIFORWARD_READ_TOKEN
```

### 1.3 Connect the phone and app

1. Open `https://YOUR-DEPLOYMENT.convex.site/health`. Expect `{"ok":true}`.
   This checks the HTTP route only. It doesn't test either credential.
2. Set the phone's `url` to that site's `/v1/messages` URL and apply both
   tokens using the [phone setup instructions](../README.md#471-connect-the-phone-to-convex).
   The firmware includes public CA roots in `/system/kaiforward/ca.pem`.
3. Set the [Android receiver origin](../android/README.md#build-and-install)
   to the same HTTPS site without the path. Enter the read token in the app.
4. To check the full path, send an SMS to the phone. Look for the record in
   `messages`, then refresh the Android inbox.

The read token grants access to the entire deployment's message history.
When rotating it, change `app_token` on the phone and update Android clients
and any authenticated update host. If you rotate the upload token, update the
phone and [refresh the relay credentials](../call-relay/README.md#set-up).

## 2. Upload SMSes

Send `POST /v1/messages` with `Authorization: Bearer <KAIFORWARD_TOKEN>`,
a positive `Content-Length` and a UTF-8 JSON body of at most 1 MiB.
The receiver identifies the phone by its token and ignores `device_id`.

```json
{
  "messages": [
    {
      "key": "42:1700000000000",
      "id": 42,
      "timestamp": 1700000000000,
      "sender": "Example",
      "body": "Hello",
      "direction": "received",
      "sim_slot": 1
    }
  ]
}
```

| Field | Validation |
| --- | --- |
| `messages` | 1–50 messages with distinct keys per batch |
| `id` and `timestamp` | Nonnegative safe integers. Timestamp is in Unix milliseconds and must be below 10¹⁴. |
| `key` | Exactly `id:timestamp` |
| `sender` and `recipient` | Strings up to 128 UTF-16 units. Recipient defaults to an empty string and is required for sent SMSes. |
| `body` | String up to 65,536 UTF-16 units |
| `direction` | `received` (default) or `sent` |
| `sim_slot` | Optional, either 1 or 2 |

The example returns `{"accepted":["42:1700000000000"]}`. The phone relies on
this response to mark an upload complete. Convex stores the whole batch in
one transaction. Replaying identical content returns the same key without
creating another row or alert. Conflicting content for a stored key rolls
back the batch.

<a name="android-viewer-read-api"></a>

## 3. Read and search messages

Use `Authorization: Bearer <KAIFORWARD_READ_TOKEN>` for every route below.
Responses use `Cache-Control: no-store`. Each page contains up to 25 items.
Treat `cursor` as opaque and stop when it is `null`. For GET requests, URL-encode
the next cursor as `?cursor=...`. For POST requests, return it in the JSON body
with the same conversation or query. Changing either requires a fresh cursor.

| Request | First page | Results |
| --- | --- | --- |
| `GET /v1/conversations` | No parameters | Distinct conversations, newest first |
| `GET /v1/messages` | No parameters | All messages, newest first |
| `POST /v1/messages/thread` | `{"conversation":"+880123456","cursor":null}` | One conversation, newest first |
| `POST /v1/messages/search` | `{"query":"payment","cursor":null}` | Matches in relevance order |

History, thread and search responses include `messages` and `cursor`. A full
message includes `key`, `id`, `timestamp`, `sender`, `recipient`, `body`,
`direction`, optional `simSlot` and server arrival time `receivedAt`.
Database metadata and derived index fields stay on the server.

<a name="paginated-conversation-history"></a>

### 3.1 Paginated conversation history

For the first thread page, send the normalized conversation key and a null
cursor. Reuse the same key on subsequent pages. The `by_conversation_timestamp`
index keeps unrelated messages out of the thread.

```json
{"conversation":"+880123456","cursor":null}
```

<a name="conversation-inbox"></a>

### 3.2 Conversation inbox

Inbox responses include `conversations`, `syncedAt` and `cursor`. Each entry
contains `key`, `number`, `lastMessage` and `lastIncomingAt`. The preview
contains at most 256 Unicode code points. Open the thread for the full body.
Threads also return `syncedAt`. Android uses these times to track unread
messages locally.

The conversation key comes from the incoming sender or outgoing recipient.
Numeric keys preserve digits and the plus sign. Sender IDs with letters are
trimmed and lowercased. Contact names stay on Android. The same mutation
inserts the message, assigns its conversation and updates the latest preview.
Delayed older messages cannot replace newer previews. Message keys break ties
when timestamps match.

<a name="paginated-server-search"></a>

### 3.3 Search

The `search_messages` index covers message bodies, sender IDs and sender and
recipient numbers. Search matches words and prefixes case-insensitively.
Formatted phone numbers are normalized to digits. A query can contain up to
256 UTF-16 units, 16 terms and 32 Unicode code points per term. Keep search
terms in the request body. Thread and search requests each allow 16 KiB.

## 4. Index existing messages

New uploads populate both indexes automatically. For older deployments,
run these actions from `receiver/`. Finish the first migration before starting
the second. Omit `--prod` to target development.

```sh
npx convex run --prod messages:rebuildSearch '{"cursor":null}'
npx convex run --prod messages:rebuildConversations '{"cursor":null}'
```

Each action processes bounded batches. If the returned `cursor` is non-null,
repeat that action with the returned value in place of `null` until it finishes.
Use a fresh null cursor for the next action.

- `rebuildSearch` fills missing search text and normalized conversation keys.
  It processes at most 100 batches per invocation and reports the patched count.
- `rebuildConversations` assigns conversation IDs and updates inbox summaries.
  It reports `assigned` and `cursor` and can run alongside new uploads.

Both actions are safe to rerun. They preserve original SMS fields and do not
send notifications for history.

<a name="android-push-delivery"></a>

## 5. Android push delivery

Follow the [Firebase setup](../android/README.md#new-message-push-notifications)
to configure `FIREBASE_SERVICE_ACCOUNT_JSON` and build a push-enabled APK.

`POST /v1/push/devices` uses the read token and accepts up to 8 KiB of JSON.

```json
{"installation":"<UUID>","token":"<FCM registration token>"}
```

The receiver updates one record per installation and stores a hash of the
authorizing credential. Public queries never return registration tokens.
Each new incoming message schedules delivery to registered devices in the
same transaction as the insert. Node actions use short-lived OAuth credentials
to send sender and text previews through FCM HTTP v1. The payload excludes
Firebase credentials and the read token.

Missing Firebase configuration leaves SMS storage working. Invalid registrations
are removed and temporary errors retried with exponential backoff. Check the
Convex function logs if new messages appear without notifications.

## 6. Diagnose requests and run tests

| HTTP status | What to check |
| --- | --- |
| 400 | JSON, required fields, duplicate keys within a batch or a cursor reused with a different query |
| 401 | Bearer token and deployment. Uploads and reads use different values. |
| 409 | A stored message already has this key with different content. Inspect the source record before retrying. |
| 413 | Body size and upload `Content-Length` |
| 503 | The deployment is missing the required token. |

```sh
npm test
npm run typecheck
```

See [HTTP routes](convex/http.ts) for validation and [message storage](convex/messages.ts)
for pagination, replay handling and migrations.
