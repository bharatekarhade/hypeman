# Hypeman

A Spring Boot API (`src/`) and its iOS app (`ios/`).

## Server

You need JDK 25 and Docker. Processing uploaded pack clips also needs `ffmpeg` and `ffprobe` on your PATH.

```sh
cp .env.example .env    # then fill in the values
./mvnw spring-boot:run
```

This starts the Postgres service from `compose.yaml` on its own, on host port 5433.

`spring-boot:run` turns on the `local` profile, which reads `.env` and uses a throwaway sign-in key. In IntelliJ, run
**Hypeman (local)** (from `.run/`), which does the same; a plain run of `HypemanApplication` has no profile and stops
asking for `HYPEMAN_AUTH_SIGNING_KEY`.

To run the production image against that database instead:

```sh
docker compose --profile app up --build
```

The API listens on port 8080 either way.

### Tests

```sh
./mvnw test
```

The tests use Testcontainers, so Docker has to be running.

### Migrations

Flyway migrations live in `src/main/resources/db/migration`.

### API

Everything is under `/v1`. Errors come back as `{code, message, requestId}`.

| Endpoint | Who | What |
|---|---|---|
| `POST /auth/apple`, `/auth/google`, `/auth/refresh` | anyone | Sign in, and swap a refresh token for new tokens |
| `POST /auth/logout` | signed in | Sign this device out |
| `GET`, `PATCH`, `DELETE /me` | signed in | The account; deleting it deletes everything the server keeps for it |
| `GET /packs` | anyone | The store's catalog: each pack's `ownerName` ("by …") and `featured` (Hypeman's own). `?section=featured` or `community` for one shelf. Signed in, packs from people the user blocked are left out |
| `/me/packs/**`, `/me/clips/**` | signed in | A user's own packs (community packs, free): create a draft, upload its four clips (with trim and edits), change it while it's a draft or rejected, `POST /me/packs/{id}/submit` with `termsAccepted` (needs four ready clips and a display name, which is saved onto the pack as its "by …"), and `DELETE` (deletes it before it's live, pulls it after). Anyone else's pack is a 404 |
| `POST /packs/{id}/report` | anyone | Report a pack in the store: `reason` (COPYRIGHT, OFFENSIVE, IMPERSONATION, CHILD_SAFETY, SPAM, OTHER) and an optional `note`. Signed in: once per pack while open, 20 a day; signed out: 30 an hour per pack. Three open reports from different signed-in people hide a community pack until they're handled |
| `/me/blocks` | signed in | `POST` with a `packId` blocks the person who made it, `GET` lists who you blocked (by one of their packs, never their account id), `DELETE /me/blocks/{packId}` unblocks. Hypeman's packs can't be blocked |
| `POST /packs/taken-down` | anyone | Given up to 200 pack ids from a phone, which were taken down for breaking the rules (or because their maker deleted their account): the app deletes those. A pack its owner removed isn't in the list; people who have it keep it |
| `GET /packs/{id}/preview` | anyone | A pack in the store before it's used or bought: each clip's still and line, and signed video links for START (every clip on a free pack). Not counted as a download |
| `POST /packs/{id}/media` | anyone for a free pack, signed in for a paid one | Signed links to a pack's clips; a paid pack needs its purchase, and a pulled one still downloads for its buyers. Each call counts as a download |
| `GET`, `POST /purchases` | signed in | What the user bought, with the details of any pulled packs among them; report a StoreKit purchase or restore |
| `POST /app-store/notifications` | Apple | Refunds and revocations |
| `GET /goals?since=`, `PUT /goals` | signed in | Goal sync: pull what changed since the last cursor, push up to 500 changes |
| `/admin/**` | admin token | Making, publishing, editing and pulling packs (`PATCH /admin/packs/{id}`, `PATCH /admin/clips/{id}`, `POST /admin/packs/{id}/remove`), download numbers (`GET /admin/packs/downloads`), bans and the audit log. A live pack's new video waits beside the current one until it's processed, then swaps in; each change raises the pack's `contentVersion`, which the app uses to download it again. Community packs: `GET /admin/review` (the queue, oldest first, with clips to watch), `POST /admin/packs/{id}/approve` with the `contentVersion` watched (a pack that changed since is a 409), `/reject` and `/takedown` with a reason (a takedown can add a strike; three stop someone submitting), `GET /admin/reports` (open reports by pack, with whether it's hidden), `POST /admin/packs/{id}/reports/dismiss`, `POST /admin/users/{id}/strike`. `/publish` is for Hypeman's own packs only |

The admin page at `/admin/index.html` drives the pack endpoints from a browser: sign in with the admin token, create a
pack, upload its four clips, publish it, pull it. Its **Review** tab lists submitted community packs to watch and
approve or reject (with a reason the owner sees); **Reports** lists open reports by pack, to dismiss or take down (with
an optional strike). Community packs are watch-only there: only their owners change them. Uploads go straight to S3, so the media bucket needs a CORS rule that
allows `PUT` with a `Content-Type` header from the page's address (`http://localhost:8080` locally).

A clip is up to 15 seconds. Picking a video (up to 3 minutes and 150 MB) opens the clip editor: the part to keep, a crop
(9:16 or free), turning and mirroring, which frame becomes the still, and a volume boost. The file itself is uploaded
untouched with those choices (`trimStartMs`, `trimEndMs` and `edits`), they're saved on the clip (`clips.edits`, JSON),
and ffmpeg applies them when it processes the clip, so a retry gives the same result. A clip can also be sound only (M4A, MP3, WAV, CAF or AAC, say a voice memo): processing turns it into a 720×1280 video of the pack's cover, or of the Hazard still in `src/main/resources/media/hazard-still.png`. The admin page's editor takes videos only. Each processed clip can be
watched on its card, as people will get it. The editor and the previews are meant for creators too.

Once a day (4:00 Tokyo time) a cleanup looks for pack media nothing uses any more: originals and processed files that
were replaced, files of deleted packs, and a taken-down pack's files 30 days after the takedown. Only files older than
30 days count, so nothing mid-upload is touched. It **only logs** what it would delete until
`HYPEMAN_MEDIA_CLEANUP_DELETE=true`. Listing the bucket needs `s3:ListBucket` on the AWS key, besides get, put and delete.

The privacy policy is a static page at `/privacy` (`src/main/resources/static/privacy.html`), open to anyone. The app's
privacy link is built from its API address, so the page goes live wherever the API does. Change the page whenever what
the app or the server keeps changes.

## iOS

Open `ios/Hypeman.xcodeproj` in Xcode. Shared code is in the `ios/HypemanKit` Swift package, and
`ios/Hypeman.storekit` is the StoreKit configuration file for testing purchases.

The app talks to the server named by the `HYPEMAN_API_BASE_URL` build setting on the app target: `http://localhost:8080`
for Debug and the production address for Release. A debug build can open on a given tab with the launch argument
`-tab packs` or `-tab me`.
