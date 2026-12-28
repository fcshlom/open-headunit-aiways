# Aiways build: self-update and logs

`com.aiways.headunit` is this fork's own package, so it installs next to the stock Open Headunit. Like the head-unit launcher ([fcshlom/Aiways_Luncher](https://github.com/fcshlom/Aiways_Luncher)), it updates itself and sends its logs to the own backend. Nothing is entered on the car: the launcher hands over the server, the API key and the T-Box time.

## How it works

| Part | Where | What |
|---|---|---|
| Settings | `AiwaysConfigReceiver` | The launcher's broadcast `com.aiways.headunit.CONFIG`, every ~15 min. It is guarded on both sides by the signature permission `com.aiways.permission.HEADUNIT_LINK`, so this app must be signed with the launcher's preview key. |
| Logs | `AiwaysLog` | Every line AppLog writes, plus this package's own events, go to `Android/data/com.aiways.headunit/files/logs/headunit-YYYY-MM-DD.log`. Kept 7 days. |
| Upload | `AiwaysSyncService` | Runs on every broadcast and sends what the day files gained (`POST /launcher/logs`). The launcher repo's `car-logs` job copies the files to GitHub (`car-logs` branch). |
| Update | `AiwaysSyncService` | At most every hour: `GET /app/latest?abi=headunit`. A newer build is downloaded, its sha256 is checked, and it is installed with `su 0 pm install -r` (no tap, since 4.0.0-aiways.28). Without root, Android's installer opens and asks once. |
| Navigation | `AapNavigationHelper` | Every turn Android Auto reports (any nav app) goes out as the broadcast `com.andrerinas.headunitrevived.NAVIGATION_UPDATE`, guarded by the signature permission `com.andrerinas.headunitrevived.permission.NAVIGATION_UPDATE`. The launcher holds it and shows the next turn on its control bar. Until 4.0.0-aiways.9 the manifest declared the permission under another name, so nobody could receive the broadcast. |
| Default mode | `WifiLauncherMode.DEFAULT` | Headunit Server → Auto: it finds the phone on the T-Box Wi-Fi or on the phone's hotspot. Native (Wi-Fi Direct / its own hotspot) reboots this head unit. |

Before the launcher has sent the T-Box time, nothing is uploaded: TLS needs the real date, and the head unit's clock is years off.

## Publishing (`.github/workflows/publish-headunit.yml`)

On every push to `main` or `claude/**`: build `githubDebug`, sign it with the launcher's key, and upload it to channel `headunit`.

- Raise `VERSION_CODE` in `aiways/version.properties` with every change. The backend takes 1..999 and the car installs only a higher build.
- Secrets in this repository:
  - `AIWAYS_SIGNING_P12_BASE64`: `base64 -w0 tools/preview/preview-debug.p12` from Aiways_Luncher.
  - `AIWAYS_ADMIN_USER`, `AIWAYS_ADMIN_PASSWORD`: same as in Aiways_Luncher.
- The backend needs the `headunit` channel (aiways-monorepo PR #65).

## Known settings for this head unit

| Setting | Value | Why |
|---|---|---|
| Rendering backend (view mode) | **TextureView** (the default) | With SurfaceView, touches answered about 3 s late, most of all while navigating. Switching back to TextureView fixed it (reported from the car, November 2026). Do not change the default to SurfaceView. |

If the picture reacts late again, check this setting first. With TextureView the logs of 21 Oct show the unit's own path is short: hardware decode about 50 ms, a video queue of a few frames, 22 of 30 frames per second displayed.

## Reading the logs

The day files (`headunit-YYYY-MM-DD.log`) reach the `car-logs` branch of fcshlom/Aiways_Luncher under `logs/<owner>/`. They arrive only while the launcher sends its `com.aiways.headunit.CONFIG` broadcast (launcher 4.69.6 and later).

A tap's round trip, stage by stage, and the line that measures each one. All of them print about every 5 or 30 s during a session:

| Stage | Line to search for | Healthy on this unit |
|---|---|---|
| Touch screen to the app, send queue, socket write | `touch latency over` (since aiways.8; only in windows with a touch) | a few ms each |
| Uplink blocked | `uplink blocked on` (only when a write stalls) | absent |
| Phone to unit: frames queued on the way | `video link lag over` (since aiways.8) | well under 200 ms; it is measured against the best moment of the session |
| What the phone sends | `inbound rate over` | up to about 490 kB/s of video while a map moves |
| Reader and video queue | `transport dispatch over` | `videoQueue` under 10, `videoShed=0`, `blocks=0` |
| Decoder | `Throughput over` | 29-30 fps, `decodeLatency` about 50 ms, `dropped=0` |
| Display | `TextureProjectionView: displayed` | 22 fps, `longFrames=0` |
| Which renderer is in use | `Projection backend: viewMode=` | `TEXTURE` |
| Session start and end | `session state` | `disconnected (link_lost)` means the Wi-Fi link dropped |

If taps answer late: find the minute in the log and read the table top to bottom. The first stage that is far from its healthy value is where the time goes. If every stage is healthy, the delay is inside the phone.

## Wireless setup test (4.0.0-aiways.10)

Stage B of "Wireless the standard way" in [AIWAYS.md](../AIWAYS.md): does Android Auto dial this unit by itself, once the phone has scanned the setup QR, when the phone's Bluetooth connects to the car? The test only listens; it never starts a projection, so Headunit Server keeps working as before.

| Part | Where | What |
|---|---|---|
| Screen | `AiwaysWirelessSetupActivity`, icon "AA wireless test" in the launcher's app list | Reads the T-Box AP's name and key from `/usrdata/tbox_daemon.conf` (FTP), its BSSID from a Wi-Fi scan, this unit's `usb0` address, and Adayo's Bluetooth address (`IBTService` 31). Every field can be corrected by hand. "Show QR and start" draws Android Auto's setup QR (`ProjectionDeepLink`, port 5299) and arms the listener |
| Listener | `AiwaysWppProbeService` | Port 5299, only while armed. The launcher's CONFIG broadcast restarts it after a reboot. Each dial is logged, then TLS is opened as the client (the role the phone expects) to log the phone's certificate, and the connection is closed |

In the car:

1. Car on, phone connected to the car's Bluetooth as usual. Open "AA wireless test" and check the fields.
2. "Show QR and start", then scan the QR with the phone's camera. Android Auto opens: confirm.
3. Switch the phone's Bluetooth off and on, with the car still on. The unit's `usb0` address changes on every boot, so a reboot would send the phone to an old address. That is why this step does not switch the car off.
4. Success is a `DIAL from 192.168.1.x` line on the screen, followed by `TLS ... ok`.
5. Undo: on the phone, Android Auto settings > Previously connected cars > forget the car. Then "Stop the test" on the unit. Until then the phone may keep dialling the unit whenever it connects to the car.

In the day log, look for `[wpp-test]`: what was read (the key never goes to the log), the QR's values, and every dial.

## Turn images for the driver's display (4.0.0-aiways.11)

The launcher draws the next turn on the driver's display. From the codes alone it cannot draw a roundabout right: "exit 2" is a left turn in a roundabout with three arms and straight ahead in one with four, and the phone has sent no exit angle so far (`turn_angle` 0 in every launcher log). So the navigation service is now announced as `CustomImageSupported` with 256 x 256, 32-bit images, instead of `ImageCodesOnly`. A nav app that honours it sends its own picture of the next turn in `NextTurnDetail.image` (PNG).

The `NAVIGATION_UPDATE` broadcast carries four new extras:
- `turn_image`: the PNG bytes, only when the phone sent a picture.
- `maneuver_type`: the instrument-cluster `NavigationManeuver.NavigationType` of the next step, or -1 (34 = roundabout anticlockwise, 35 = the same with an exit angle).
- `lane_shapes`: the directions of the highlighted lanes of the next step (`LaneDirection.Shape`: 1 straight, 4/5 left/right, ...). Waze gives some roundabouts "turn left / straight / right" instructions instead of an exit number; the highlighted lane then says which way the exit goes, even without an angle.
- `cue_text`: the nav app's own text for the next step (`NavigationCue.alternate_text`), or empty.

`turn_number` and `turn_angle` now come only from fields the phone really set. An unset proto2 int reads 0, which used to hide the legacy `NextTurnDetail` values. The log line `Nav: NextTurnDetail` shows `image=<n> bytes` or `image=none`.

## Snapshots of the turn card (4.0.0-aiways.12)

Waze sends the car only "enter roundabout" and one picture: no exit number, no lanes, no angle (every turn in the launcher's log of 22 November). That picture once showed a left-exit roundabout with its exit on the right, while Waze's own turn card on the Android Auto screen was right and showed the lanes as well. The plan is to show that card on the driver's display. Step 1 is finding where Waze draws it.

`AiwaysTurnCard` takes a snapshot of the projection (the TextureView, scaled to 960 px wide, JPEG) and writes it to the log as `[turncard] frame WxH event=<n> in <m> m jpeg=<base64>`. It does this when the next maneuver changes, and at a roundabout also at 800, 300, 100 and 0 m. There are at most 40 a day, because a frame shows the map, so where the car is. Only the TextureView projection, the Aiways default, can be read back. Step 2 crops the card from the frame and sends it to the launcher.

## Room for this app's own log lines (4.0.0-aiways.13)

The day log was capped at 5 MB. The projection's own debug lines (an ack for every video frame) filled that by the first drive of the day. Both the 22 and 23 November files stopped at exactly 5,242,970 bytes, and the turn card snapshots of the 05:47–06:05 drive on 23 November were lost with everything else. Now AppLog's lines still stop at 5 MB a day, and this package's own events (`[turncard]`, `[sync]`, `[wifi]`, ...) go on up to 15 MB a day. The backend takes up to 20 MB per day file.

The turn card snapshots now cover every maneuver at 300 m, 100 m and at the turn itself, where Waze shows lanes and junction details, not only roundabouts. Roundabouts still also get one at 800 m. The cap is 80 a day.

## The roundabout icon from the screen (4.0.0-aiways.14)

Before a roundabout Waze sends the car one generic picture, the same for every roundabout: one picture for the three roundabouts of 23 November. The icon on Waze's own turn card on the Android Auto screen already shows the real exit, from 1.7 km and 450 m before the roundabout on (the `[turncard]` snapshots). The real exit picture reaches the car only inside the roundabout.

`AiwaysTurnIcon` cuts that icon from the screen. It does this only while the next maneuver is a roundabout, once a second. The box sits right of Android Auto's rail, left of the distance: x 58..92, y 22..50 of the 960 x 330 snapshots, kept as fractions of the view. A crop counts only with a dark border (the card) and 2–50 % bright pixels inside (the white icon), so nothing is sent when Waze shrinks the card for an alert. It is sent as `com.aiways.headunit.TURN_ICON` with the PNG in `icon` and the event in `event`, under the navigation broadcast's signature permission: when the icon changes, and an unchanged one again every 2 s (the launcher keeps an icon for 3 s). The view is read at half size into one reused bitmap on the main thread, and the crop is checked in one reused array; the PNG is compressed and sent on a worker thread. The navigation callback only posts the event to the main thread, and the TextureView stays private to `AiwaysTurnCard`, which reads it for `AiwaysTurnIcon`. The log shows `[turnicon] icon WxH sent` or `no icon on the screen: <why>` once per roundabout. The launcher (4.80.0) draws it on the driver's display.

## The roundabout's exit read from the screen (4.0.0-aiways.15)

On the drive of 23 November the icon of 4.0.0-aiways.14 looked blurred on the driver's display: it is only about 34 x 28 pixels on the screen. When another app's page (Spotify) or a notification covered the corner, part of that was sent instead.

Now `AiwaysRoundaboutReader` reads the exit's direction from the icon, and the launcher draws its own sharp icon at that angle. Waze draws a roundabout as a ring, with the entry as a stem from below and the exit as an arrow leaving the ring. The reader finds the ring (the brightest rim around a dark centre), checks the stem below it, and takes the brightest ray outside the ring as the exit. No second ray may be bright. The angle is in degrees anticlockwise from the entry (right 90, straight 180, left 270), rounded to 45.

- **Checked on:** the crops of 23 November. The left exits (morning and evening) read 270, the right exit 90, and the straight one 180. Spotify's pages, a WhatsApp notification and a plain turn arrow read nothing. These crops are the unit test `AiwaysRoundaboutReaderTest`.
- **Confirmed:** an angle counts only when two reads in a row agree. It is then kept for the rest of that roundabout, also while another app or a notification covers the corner.
- **Forgotten:** when the next maneuver is no roundabout, after the roundabout itself (event 12), and when the distance jumps up (the next roundabout).
- **Threads:** the main thread only reads the screen at half size and copies the crop out. The reading and the broadcast run on a worker thread.
- **Sent:** every second while an angle is known, as `com.aiways.headunit.TURN_ICON` with the angle in `exit_deg` and the event in `event`. The picture (`icon`) is no longer sent.
- **Log:** `[turnicon] event 11: exit 270 (265) ring … stem … out …/…` when the angle is found or changes, and `no exit: <why> …` once per roundabout when the screen shows none.

## Wireless Android Auto after the car is switched off (4.0.0-aiways.16)

On 24 November wireless Android Auto failed for the whole noon drive. The app reached the phone's head unit server (port 5277) 47 times between 13:09 and 13:21, on the T-Box WiFi and on the phone's hotspot. Every time the phone accepted the connection and never answered (`session state failed (peer_silent)`). At 13:21 the phone was plugged in by USB and projected at once, and wireless worked again on the afternoon drive.

The likely cause is the end of the morning drive of 23 November: the car was switched off at 07:28 in the middle of a wireless session. The head unit runs on for 20–27 s after the car goes off and then loses power, but it sends none of the ACC intents other units send, so the app never closed the session. A session that vanishes without a ByeBye leaves Android Auto's head unit server on the phone waiting for that peer, with no timeout, and it answers no one after it. Only a USB session or a phone restart clears that.

- **Car off and on from the launcher:** the launcher (4.82.0, `AaCarOff`) watches `CARSET_PWR_STS` (3 on, 1 off) and sends `com.aiways.headunit.CAR_POWER` with `on`, under the signature permission `com.aiways.permission.HEADUNIT_LINK` (`AiwaysCarPower`). It sends the off at once when the driver walked away (the car goes off as the driver's door closes with the key outside, or by the launcher's AutoOff) and when no session runs. When the car is switched off with no one leaving, it first asks on the screen ("close Android Auto?", closing by itself after 20 s; "keep running" holds it until the driver's door opens). On off, `AapService` handles it like an explicit ACC off: it closes every route with a ByeBye while the link still works. Until the car is on again nothing dials the phone: no reconnect, no discovery sweep, and a sweep already running dials nothing. On on, discovery starts again. Log: `WakeDetect: car switched off (launcher, CARSET_PWR_STS)`, `AapService: <trigger> with a live session — closing it now`, `Discovery not started — the car is off`.
- **A hint on the launcher's screen:** after 3 silent attempts in a row with a head unit server (any address), the app asks the launcher to show "Wireless Android Auto: the phone is not answering. Plug the phone in by USB once" (`AiwaysServerHint`, `com.adayo.radio.AA_SERVER_STUCK`, same permission), again every 5 minutes while it lasts. A session that projects ends it. The app's own banner for this sits on its main screen, which nobody sees while driving. Log: `[hint] the phone's head unit server at <ip>:5277 accepted N connections in a row without answering`.
- **The end of a session in the day log:** the car runs the log at VERBOSE, and the per-frame debug lines (`SSL Decrypt`, `RECV: VIDEO Media Data`, `VIDEO Codec/Media Data Ack`) were 40,000 of the 46,000 lines of the 23 and 24 November files. They used up AppLog's 5 MB of the day in the first drive, so the 23 November file stops at 05:46 although the car drove until 07:28. Now a DEBUG or VERBOSE line is written only while its kind (the line without its thread and numbers) has had fewer than 20 lines in the last 10 minutes; the next one after a gap says `(+N like this left out)` (`DayLogThrottle`). INFO and above always go through. Replayed on the two files, AppLog's lines shrink from 4.7 MB to 206 KB (23 November, 05:11–05:46) and from 5.2 MB to 402 KB (24 November, 13:05–13:27), so the 5 MB of the day now last for hours of driving.

## Hebrew typing in Android Auto: tried and removed (4.0.0-aiways.17 to .19)

Android Auto's keyboard is drawn by the phone and has no Hebrew layout, and the projection protocol cannot carry text (its input channel sends key codes, which the phone maps to Latin letters). 4.0.0-aiways.17 and .18 tried a workaround: the unit showed its own Hebrew keyboard and sent the text over TCP 47110 to an accessibility service in aiwaysapp (build 102), which wrote it into the focused text field.

Result in the car (25 and 26 November 2026): the text went in only when the field was open on the phone's own screen. The service did not reach the search field on Android Auto's screen. Over USB there is no network path to the phone at all. That made it too cumbersome, so both sides were removed (this app in 4.0.0-aiways.19, aiwaysapp in build 103). A follow-up idea, opening a Waze search on the phone from the text, would still need a component on the phone and was dropped with it.

## A map for the driver's display: the cluster test (4.0.0-aiways.20)

The launcher already draws the next turn on the driver's display: the head unit's second display (1920 x 720) goes to the driver's display, which shows its top-left 270 x 480 in the right-hand panel (launcher `ClusterNav`). Android Auto can send a map for exactly such a screen. A head unit announces an extra video sink whose `display_type` is `CLUSTER`, and the phone's navigation app renders a second, separate map video for it. Google's Desktop Head Unit tests this with `[display:cluster]`, `displaytype = cluster`. DiAuto, an Open Headunit fork for BYD cars, shows Waze's map on the dashboard this way (its PR #44). In DiAuto's tests Google Maps on one phone restarted the projection when guidance began (PR #43, unresolved), so Waze is the better first try.

This build only asks and listens. Nothing is decoded or shown on the car yet. `AiwaysClusterTest`:

- **Announces** the driver's display on every connection: a video sink on channel 14 (`display_id` 1, `display_type` CLUSTER, H.264, 30 fps) and an input service bound to display 1 on channel 15 (D-pad keys only), as aa-proxy-rs does. Our generated proto classes lack those fields (`MediaSinkService` 6 and 7, `InputSourceService` 5), so they go out as unknown fields. The protocol version stays 1.2, as in DiAuto's merged build.
- **Answers like a car:** setup is answered ready (`max_unacked` 4). A video focus request on channel 14 is answered with the mode asked for. On the main channel a NATIVE request means "the driver left Android Auto", so channel 14 never reaches that code. The app's own focus grant waits until the main picture has run for 1.5 s; granted earlier, a phone can leave the main screen on "Android Auto is starting". Every complete frame is acked.
- **Two descriptions, one per connection** (`AiwaysClusterLadder`):
  - Rung 0 is 1280 x 720 with no margins, density 160: what a phone accepted in DiAuto's tests.
  - Rung 1 is tried once rung 0 has streamed 10 frames: 800 x 480 with a 530 px width margin, so the phone draws into the middle 270 x 480, the size of the panel, pixel for pixel.
- **Stops by itself:** a session that announced the driver's display counts as a strike against its rung when it ended within 2 minutes of service discovery before the phone had sent 10 cluster frames, or when the phone itself ended it within 30 s of starting the cluster stream. The driver leaving Android Auto, a settings restart and the car going off do not count. A strike on rung 1 goes back to rung 0. A strike on rung 0 stops announcing for the rest of this version. The next build starts with no strikes. An early end on a rung that has already streamed is forgiven up to 3 times in a row (4.0.0-aiways.27, see below).

In the day log, look for `[cluster]`:

| Line | Means |
|---|---|
| `announcing the driver's display as a cluster: rung N ...` | sent with service discovery |
| `the phone opened CLUSTER_VIDEO (channel 14 ...)`, `setup from the phone` | the phone accepted the description |
| `video focus request: mode ...`, `granted the cluster video focus` | the focus exchange |
| `START: the phone starts the cluster stream ...` | the phone is sending a map (expected only while navigating) |
| `codec config`, `first frame`, `stream: N frames, K kB in 30 s` | the stream itself |
| `rung 0 streams. The next connection announces rung 1 ...` | rung 0 worked |
| `session ... after N s with rung R: F cluster frames` | the end of every session that announced it |
| `strike against rung R: ...`, `not announced: the test is off ...` | the test stopped itself |
| `dump <id> part i/N base64=...` | a few seconds of the raw stream |

**Seeing the map:** once per stream start, at most 3 a day, the app writes up to 4 s (60 frames, never more than 1 MB) of the stream from its first keyframe, with the codec config in front, base64 in 48 KB parts. Like the `[turncard]` snapshots it shows the map, so where the car was. To turn the dumps into pictures:

```sh
python3 aiways/cluster_dump.py headunit-YYYY-MM-DD.log out/
# out/cluster-<id>.h264, and out/cluster-<id>-NN.png when ffmpeg is installed
```

**What decides the next step:**

- No `the phone opened CLUSTER_VIDEO` after `announcing ...`: the phone ignores the description.
- Sessions that end right after `announcing ...`, followed by a strike: the phone refuses it.
- `START` and frames while Waze or Google Maps navigates: the map is there. The next build decodes it into a window on the second display, in the launcher's 270 x 480 area.

## The map on the driver's display (4.0.0-aiways.21)

The first car test of 4.0.0-aiways.20 (27 November) worked: the phone accepted the driver's display 2 s after connecting, and streamed its map at about 27 frames a second, 70 KB/s, 1280 x 720, for as long as navigation ran. The main screen did not suffer: 29–30 fps decoded, nothing dropped. The map is the map only: no turn card, no distance.

Now `AiwaysClusterMap` shows that map on the driver's display when the launcher asks for it. The launcher decides between its own turn card ("arrows") and the map with its banner on top ("map"), and can be switched from its bottom bar, by voice and on the Live data screen.

- **Between the two apps:**
  - The launcher sends `com.aiways.headunit.CLUSTER_MAP` with `show` every few seconds while guidance runs. Without a request for 10 s the map goes, so a launcher that died cannot leave it standing.
  - This app answers with `com.adayo.radio.CLUSTER_MAP_STATE` (`showing`, `reason`) on every change and every 2 s. `showing` is true only while frames reach the panel (one in the last 3 s). The launcher draws its full card again when the answer is false or stops coming.
  - Both go under the signature permission `com.aiways.permission.HEADUNIT_LINK`.
- **The window:** a TextureView of 270 x 480 at the top-left corner of the second display, the part the driver's display shows. It uses `TYPE_SYSTEM_OVERLAY`: above Adayo's page (`TYPE_SYSTEM_ALERT`) and below the launcher's window (`TYPE_SYSTEM_ERROR`), so the launcher's banner is drawn over the map. The picture is scaled so the phone's drawing area fills the panel's height, centred and cut at the sides (`AiwaysClusterGeometry`): 1280 x 720 shows its middle 405 x 720 at two thirds, and the fitted 800 x 480 description its middle 270 x 480 at full size.
- **The decoder** (`AiwaysClusterDecoder`) is a second hardware decoder on its own thread. Frames go straight from the reader thread into a queue of 30. When the queue is full the backlog is dropped and the decoder waits for the next keyframe, so the map never smears.
- **Keyframes:** a decoder that joins a running stream needs one, and the phone sends one only every minute or so. So the window asks for one with a focus release on channel 14 and a regain 400 ms later, the cycle that works for the main screen. It asks again every 5 s while the decoder still waits. The phone answers the release with STOP and the regain with a new START. A STOP keeps the window: the map is only reported as not showing until frames come again.
- **Failures:** if the window cannot be added or the decoder fails, nothing is retried for 60 s, and the launcher keeps its arrows.

In the day log, look for `[clustermap]`: the launcher's requests, `window added`, `decoder started`, `asked the phone for a keyframe`, `first frame shown`, `map on the driver's display` or `map not showing: <why>`, and every 30 s how many frames reached the panel.

## The safety rule no longer trips on a dropped link (4.0.0-aiways.22)

On 27 November the first session of 4.0.0-aiways.21 ended 4 s after connecting, when the phone's USB connection dropped (`USB_DEVICE_DETACHED`). By then the phone had already sent 33 cluster frames. The old rule counted every session that ended within 2 minutes as the phone refusing the driver's display. It switched the driver's display off for the whole version, so the map never came, and the launcher showed its arrows all evening.

Now an early end counts only before the phone has sent 10 cluster frames, the point at which it has accepted the description. An end right after a START counts only when the phone itself closed the session (`phone_left`), not when the link dropped. `AiwaysClusterLadderTest` has the 27 November case. The new version starts with no strikes, so the driver's display is announced again.

## No more smearing in sharp turns (4.0.0-aiways.23)

On the drive of 28 November (4.0.0-aiways.22) the map reached the driver's display at about 27–28 frames a second, but it smeared in sharp turns. The log showed why: `[clustermap] map: … dropped in all` climbed by 5 to 10 frames every 30 s. The decoder threw a frame away whenever no input buffer came free within 10 ms. Every P-frame builds on the one before, so one lost frame smeared the map until the next keyframe, and the phone sends one only about once a minute. In a sharp turn the frames are largest and the decoder busiest, so that is where it showed.

Now `AiwaysClusterDecoder` never throws a frame away before decoding it:

- A frame that finds no input buffer waits and goes in first once one comes free. The queue of 30 frames, about a second, absorbs the wait.
- Only when the whole queue is full is the backlog dropped. Decoding then waits for the next keyframe and asks for one, as at the start.
- Every frame is decoded, but when the decoder hands back several at once after a stall, only the ones at least 25 ms after the last shown one go to the surface (`RenderPacer`). The rest are released unshown. At the phone's normal pace, about 37 ms apart, every frame is shown. Handing the burst back at once frees the decoder's output buffers, whose shortage kept its input buffers busy.

The log line every 30 s now separates the counts: `[clustermap] map: N frames to the panel in 30 s; in all L lost (backlog), S decoded but not shown, W before a keyframe`. `lost` should stay 0.

## The map on the home screen (4.0.0-aiways.24)

The launcher (4.85.0) now has three views for the driver's display during guidance: its default page (Adayo's own, nothing of ours), the phone's map, and the arrows. With the map on the driver's display the map shows only the call or the song on top: the map itself says where to turn. With the default page or the arrows the driver's display has no map, so the launcher shows it on its home screen, in a card at the end of its main row.

There is one stream from the phone, so `AiwaysClusterMap` puts the map in one place at a time:

- **The request** carries a `target`: `cluster` (the driver's display, as before; a request without a target is from an older launcher and means the same) or `home` with the card's place on the head unit's own screen (`x`, `y`, `w`, `h` in pixels). `AiwaysClusterGeometry.placement` checks it: a home place smaller than 64 px or off the screen is no request.
- **The launcher asks for `home`** only while its home screen is in front with nothing over it: no dialog, no climate screen, no window of its bottom bar open. It asks again at once when the card moves or something covers it, and asks for no map when it leaves (onPause). The 10 s rule still applies.
- **The window** moves with the request: it is closed and opened again at the new place, and the phone is asked for a keyframe. On the home screen it is `TYPE_PHONE`, exactly over the launcher's card: above the launcher, below the system's dialogs. It takes no touch, so a tap reaches the card under it, which opens Android Auto. The picture fills the card the same way as the panel (`AiwaysClusterGeometry.transform` with the card's size); the card keeps the panel's proportions, so nothing is cut.
- **The answer** always carries `target` now. An answer without one tells the launcher that the Android Auto app is older: it then stops asking for the home screen and its card shows the arrows instead.

In the day log, `[clustermap]`: `the launcher asks for the map on the home screen at x,y wxh`, `moving to …`, `window added on display #0 (the home screen …)`, `map on the home screen …`.


## The home-screen map stays on the screen (4.0.0-aiways.25)

Before the window opens, a home place is now also checked against the real size of the head unit's screen (`AiwaysClusterGeometry.fitsScreen`). The request check only had a generic bound of 4096 px, so a stale or wrong place could put the map off the screen or across its edge. A place that is not wholly on the screen gets no window. It is logged once (`… is not on the 1920x720 screen: no map`), and the launcher's card keeps its arrows.

## The home-screen map fills its card (4.0.0-aiways.26)

In the first drive with the map on the home screen (28 November, Hebrew, Hologram 3D) the map covered only the left half of the launcher's card, and the arrows showed through on the right. Two gaps could cause that, and both are closed:

- **The picture was fitted to the window only once**, at the size the view had when its surface first came up (`onSurfaceTextureAvailable`). A window the system lays out again at another size kept a picture fitted for the old size. Now `fitPicture` runs again whenever the view's size changes (`onSurfaceTextureSizeChanged` and every layout), and logs `picture fitted again to WxH`.
- **This unit's window manager moves and cuts overlay windows** that keep to its limits. The launcher has always needed `FLAG_LAYOUT_NO_LIMITS` for its own windows, plus a check of where they really landed (`ControlBarService.checkSheet`). The home window now has the flag too. After layout, `checkPlace` compares the window's real place and size with the card, logs a difference (`home window on the screen at …, meant for …`), and corrects it once.

## A dropped link no longer switches the map off (4.0.0-aiways.27)

On 30 November the map did not come back on the driver's display. At 10:14 the phone's USB link dropped twice within 5 s (`send incomplete (ret=-1 of 65)`, `link_lost`), 1 and 2 s after service discovery, before the phone had sent any cluster frame. The rule from 4.0.0-aiways.22 counts exactly that as the phone refusing the description. So 4.0.0-aiways.26 struck rung 1, then rung 0, and stopped announcing the driver's display for the rest of the version. Both rungs had streamed that morning. The third connection, a few seconds later, held. The launcher kept asking for the map, but the phone was never offered a driver's display.

A rung that has streamed is now proven: the phone accepted its description, so an early end there is the link's. `AiwaysClusterLadder.afterStrike` forgives such an end up to 3 times in a row and logs `no strike against rung R, which has streamed: …, so the link dropped (n of 3 forgiven in a row)`. A session that holds, or a rung that streams again, starts the count again. A fourth early end in a row is a strike, so a phone that starts refusing a proven description cannot keep the connection failing. The phone ending the session right after a cluster START is never forgiven.

The proof also outlives the version now. A new build starts with no strikes, but keeps the rungs that streamed, as long as the rungs are the same (`LADDER_ID`). A state written by 4.0.0-aiways.26 or older counts as the same rungs, which have not changed since 4.0.0-aiways.20. So this version goes straight to rung 1 (fit) on the first connection. `AiwaysClusterLadderTest` has the 30 November case.

## The map decoder got part of the timestamp (4.0.0-aiways.28)

On 30 November, with 4.0.0-aiways.27 installed, the phone accepted the driver's display at once and streamed its map. But the map window never showed a frame: `[clustermap] decoder failed: java.lang.IllegalStateException`, twice, 4 and 5 s after the decoder started.

The day's stream dump (`aiways/cluster_dump.py`) showed why. Every frame began with a 5-byte NAL unit of type 8, a PPS pointing at SPS 10, which does not exist (`ffmpeg`: `sps_id 10 out of range`). Those 5 bytes were the tail of the frame's timestamp. A DATA message carries an 8-byte timestamp in front of the H.264 data: the phone's clock in microseconds, big-endian. `AiwaysClusterDump.mediaStart` asked first whether the payload starts with a start code, and only then looked behind the timestamp. The phone had run 17.9 days without a reboot, past 2^40 us (12.7 days), so the timestamp's first bytes were `00 00 01`: a start code. The timestamp's other 5 bytes became a NAL unit, typed by the timestamp's byte 3, which changes every 71.6 minutes.

On 29 November the type was 15, which decoders skip, so the map worked. On 30 November it was 8, which replaced the real PPS 0 with one the hardware decoder cannot use. Types 1–5, 7 and 8 break the picture, so the map would have failed for about a quarter of every day, until the phone rebooted. That may also be part of the smearing seen on 28 November.

`mediaStart` now looks behind the timestamp first, as the main video does (`VideoFragmentAssembler`: offset 10 before 2). `AiwaysClusterDumpTest` has the 30 November timestamp.

**Root install.** The update check found every build since 4.0.0-aiways.19, but always ended in `su: exec failed for pm install -r … No such file or directory` and the installer. The unit's su is AOSP's, `su [uid] [command [args...]]`. It took `-c` as the user (uid 0) and looked for a program named `pm install -r FILE`. Now it runs `su 0 pm install -r FILE`, and the `-c` form only as a fallback. An update arrives without a tap. While Android Auto runs, it drops for the few seconds the install takes.

## One version request to the head unit server (4.0.0-aiways.30)

Between 24 November and 5 December the logs show long runs of `failed (peer_silent)`. The phone's head unit server took the TCP connection and never answered the version request: 27 attempts in a row on 3 December, and on 5 December it ended only when the phone was plugged in by USB. A healthy server answers in about 10 ms. Every attempt sent three requests, 2 s apart.

Upstream found (`68c2bbb5`) that a resend reaches Android Auto's head unit server only as a duplicate, and that after one it stops answering every later connection. So a socket now sends one version request and waits the whole 10 s budget for the answer. USB keeps its three tries, because a request can get lost there. `VersionRequestCountTest` covers both.

The logs cannot tell a server that was only slow on the first request, and then stuck on the duplicate, from one that was deaf from the start. A second suspect remains: a session cut by sleep or power without a ByeBye, as on 3 December. To check this build, look for `Starting version request (at most 1)` and whether runs of `peer_silent` still appear.

## 30 fps and a Wi-Fi line (4.0.0-aiways.31)

On 9, 13 and 15 December map taps answered about 5 s late. Every stage on this unit was healthy (touch to socket a few ms, `videoQueue` under 6, decoder about 85 ms). The video itself came late: `video link lag` had a median of 3.5 s with peaks of 7-9 s, and the phone sent 13-16 fps at about 230 kB/s, where the good drives up to 6 December had 30-50 ms lag and 29 fps. All the slow drives were on a new hotspot subnet (`172.30.41.x`, earlier `10.34.153.x`), so something changed on the phone or its hotspot around 7-9 December.

Two changes:
- The unit asks for 30 fps instead of 60. It never decoded more than 30 (22 displayed), so 60 only doubled the phone's encoder and Wi-Fi load. `AiwaysConfig.applyFrameRateOnce` writes it into the regular video setting once (`AiwaysConfig: video frame rate set to 30 fps`); Settings can still change it afterwards. Check `fps:30` in the `LogExporter: session` line.
- `AiwaysWifiLink: Wi-Fi link: rssi=… link=…Mbps freq=… band=…` once per rate window (about 30 s), next to `inbound rate over`. Android 4.4 has no `WifiInfo.getFrequency`, so the band comes from the scan result for the same BSSID. If lag returns with a weak signal, a low link rate or `band=2.4GHz`, the cause is the link; with a strong 5 GHz link it is the phone.

### Result: the phone's hotspot on 5 GHz (15 December)

On 15 December the driver switched the phone's hotspot from 2.4 GHz to 5 GHz. Android Auto's motion and response were much better right away: the map moves smoothly again and taps answer without the long delay. So the late video of 9-15 December was mostly the 2.4 GHz link, not the phone's encoder.

- Keep the phone's hotspot on **5 GHz** (on many phones: Hotspot → Band → 5 GHz, or "Wi-Fi 5 GHz preferred"). The unit's Wi-Fi joins 5 GHz without trouble.
- If the picture comes late again, check the hotspot's band first: a phone update or a hotspot reset can put it back on 2.4 GHz. `AiwaysWifiLink` lines with `band=2.4GHz` show it.
- Not yet checked in the logs: the `video link lag`, `inbound rate over` and `Wi-Fi link` lines of the first 5 GHz drives, to put numbers next to the driver's report.

## Gemini from the steering wheel (4.0.0-aiways.32)

A double press of the wheel's voice key opens the phone's assistant (Gemini) in Android Auto; one press still starts the launcher's own voice command. The key reaches no Android app as a key event: car control pushes it to the launcher (`onDataChange(103, 4107, [1])`, `KEYCODE_ASR`), and the launcher decides between one and two presses.

- The launcher sends `com.aiways.headunit.ASSISTANT` (extra `why`), guarded by `com.aiways.permission.HEADUNIT_LINK` like the other launcher broadcasts.
- `AiwaysAssistant` does what the assistant button on Android Auto's rail does (`CommManager.sendToggleVoiceAssistant`): `KEYCODE_SEARCH` to the phone opens the assistant, and while it is open, `BACK` closes it.
- In the log: `AiwaysAssistant: assistant asked from the wheel: …`, or `… but no session is running` when there was no Android Auto session.
- Needs launcher 4.98.0 or later. Not yet tested in the car: whether two quick presses come as two pushes from car control, and whether the phone's assistant then hears the unit's microphone.

### First car test, and the speech channel (4.0.0-aiways.33)

On 15 December the double press opened Gemini, but only when the two presses came very fast (launcher 4.98.1 gives more time), and Gemini answered from the **phone's speaker**. The reason: the audio sink is off on this car (music comes over the car's Bluetooth, launcher `AaBtAudio`), so the phone had no speech channel either, and Android Auto plays the assistant on the phone.

- With the sink off, the unit now announces the **speech channel only** (`AiwaysAudio.SPEECH_WITHOUT_SINK`, `AudioSessionConfig.speechOnly`). Music stays on Bluetooth; the assistant and the navigation prompts come over Android Auto and play on the unit, with the regular audio focus request that ducks the Bluetooth music while they speak.
- In the log: `Aiways: audio sink is off, announcing the speech channel only - music stays on Bluetooth` at every connection.
- To check in the car: Gemini's answer and the navigation prompts from the car's speakers, and Bluetooth music coming back at full volume after each prompt. If the music stays quiet or paused after a prompt, the focus request is the suspect.

## What plays, for the driver's display (4.0.0-aiways.34)

While no navigation runs, the driver's display showed Adayo's Bluetooth page: text only, for a video little more than the channel's name. The phone already sends the car more than that. On the media playback channel come the title, the artist (YouTube: the channel), the cover, the length, the playing app's name and about once a second the position. The channel is separate from the sound, so it also works with the audio sink off, as on this car. The logs of 23 to 27 December show it from Spotify and YouTube. This app only used it for its own MediaSession, and only with "sync media session" switched on.

- `AiwaysNowPlaying` sends it to the launcher as `com.adayo.radio.NOW_PLAYING`, guarded by `com.aiways.permission.HEADUNIT_LINK`: `title`, `artist`, `album`, `app`, `playing`, `duration_ms`, `position_ms` with `position_at` (elapsedRealtime), and `art`, a JPEG of at most 256 px.
- It goes out at once on a new track, a new cover, play, pause and a jump in the song, and every 5 s while playing (`AiwaysNowPlayingPolicy`). Every broadcast is complete, so a launcher that restarted has it again within seconds. The end of the session sends `ended`.
- Not in Self Mode, where the player runs on the unit itself.
- The launcher (5.1.0 or later, `AaMedia` and `ClusterNav`) draws the page and decides when: no guidance, no call, and no other source in the car. An older launcher ignores the broadcast.
- In the day log, `[nowplaying]`: `track from 'YouTube': title <n chars>, …`, `cover WxH (n bytes) -> WxH (n bytes)`, `session ended`. Titles and artists are not written.
- Not yet tested in the car: whether every player sends a cover, and how the page looks on the panel.

## Who calls, with a picture, for the driver's display (4.0.0-aiways.35)

A call runs over Bluetooth hands-free with the car's own Bluetooth module, which knows the caller's name and number but no picture. Android Auto has a service for cars that show calls behind the steering wheel, the phone status service: for each call its state, number, name, number type and a `thumbnail`. This app never announced it, so the phone never sent it.

- `AiwaysPhoneCall` announces the service on channel 12 with every connection (not in Self Mode), reads the phone's calls (message 32769) and sends the one that matters (`AiwaysPhoneCallPolicy.mainCall`: ringing, else talking, else on hold) to the launcher as `com.adayo.radio.PHONE_CALL`, guarded by `com.aiways.permission.HEADUNIT_LINK`: `state`, `name`, `number`, `number_type`, and `photo`, a JPEG of at most 256 px. At once on every change, every 5 s during the call, and `ended` when the call or the session is over.
- The launcher (5.2.0 or later, `AaCall` and `ClusterNav`) asks the Bluetooth module whether there is a call and draws the page; this only says who it is. An older launcher ignores the broadcast.
- **Stops by itself:** three sessions in a row that end within 2 minutes of the announcement, without the phone having opened the channel, stop the announcing for that app version, so a phone that refuses the service cannot keep the connection failing. A phone that opened it once is trusted for the rest of the version.
- In the day log, `[phonecall]`: `the phone opened the phone status channel`, `the phone sends its status`, `call state 4 (of 1): name <n chars>, number <n chars>, picture n bytes`, `caller's picture WxH (n bytes) -> WxH (n bytes)`, `the call is over`. Names and numbers are not written.
- Not yet tested in the car: whether the phone opens the channel, and whether it sends a picture for a contact that has one. WhatsApp calls may come without either.
