# Messages

A keypad SMS and MMS app for the Qin F21 Pro (Android 11+), in the same teal terminal style as the
Dialer. It is written from scratch, modelled on the LineageOS Messaging app, and uses that app's
MMS message code (`pdu/`, Apache 2.0).

## Keys
| Where | Keys |
|---|---|
| Conversations | Up/Down: move - OK: open - hold # (or Menu): options - Call: call |
| New chat | type a name or number - OK: chat - Call: call |
| Conversation | OK in the text box: send - Up: into the messages - OK on a message: copy, forward, delete, save - hold # outside the text box (or Menu): options - Call: call |

## What it does
SMS and MMS (pictures and group messages), delivery reports, drafts, search, archive, block,
notifications with reply and mark read, and "reply with message" while rejecting a call.

Make it the default messaging app when asked: without that it can neither receive nor store
messages. It has no internet permission; picture messages go through the phone's own MMS service
and need mobile data.

## Business messages
RCS business messages left in the phone's store by another app show the sender's name (decoded
from the agent ID) and the card's text. The Unsubscribe bar opens Google Messages: this app cannot
send RCS.

## Releases
Pushes to `main` build and publish a signed APK. The repository needs the secrets
`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD` and `KEY_ALIAS`.

The font is Cascadia Mono by Microsoft, under the SIL Open Font License (`app/src/main/assets/OFL.txt`).
