# Seal

Finish the record. Seal is a small web app that runs on your own Windows PC, watches your Ableton projects and
exports, and pushes you to *close* tracks instead of polishing them forever.

A released single is safe, because you can't touch it any more. A track on an unfinished EP never is. Seal gives it the
same cut-off early: once a track's stages are done you close it, and from then on it counts as released.

## What it does

- **Watches your folders.** Every 10 minutes it looks at the names and dates of your Ableton sets to see what you worked
  on, and picks up new WAVs from your exports folder. It never opens or changes a set.
- **Keeps every version.** Each export is copied, so exporting over `track.wav` doesn't lose the old one. Play any of
  them, or compare two at the same moment.
- **Knows which track a file is.** `AB12-fixed.wav` and `AB122.wav` belong to `AB12 Project`. Anything unclear waits under
  *Unsorted*.
- **The track as a ring.** Its waveform goes once round a circle. Click it to pin a to-do to a moment, and set where each
  section starts to see which part isn't written yet. To-dos stay with the track from one export to the next.
- **A player that shows the sound.** A spectrogram, the spectrum, the waveform and the stereo image of an export, all at the same
  moment and frequency under the pointer. Click the spectrogram to write a to-do at that time and frequency; scroll to zoom.
  Zoomed in, it follows what plays. The spectrogram can be a heatmap.
  Choose a to-do and the sight goes to it, with its text beside it.
- **Stages that add up to a percentage**, with a polish list that ends at five fixes.
- **Time in Live.** Counted while Live is in front and you touched a key or the mouse in the last five minutes, per set.
  Nothing about other programs is kept.
- **Now is the dashboard.** The to-dos of everything that is running, how each project is doing against its plan, and your
  week. *Year* has the same for a whole year: the days, the hours, the tracks and what came out. Everything that changes a project is on the project's own page.
- **Pages open clean.** *Edit* next to a list brings out its controls, and a project has one window for its name, date,
  cover and tracks. Playing, comparing, ticking stages and to-dos, writing
  notes and starting projects don't need it.
- **Closing.** Reopening a closed track takes a written reason, and Seal asks when you save one in Live anyway. Ideas
  that come too late go under *After release*.
- **One EP and one single at a time**, and at most two EP tracks in focus. The vault lists every track, and
  the exports that belong to none yet.
- **Released music.** Give each alias a folder in Settings. Every folder in it with a WAV or MP3 is a release: one track is a
  single, more are an EP, and a picture is its cover. A numbered list in a `README.md` sets the order. Seal only reads there.
- **Pace.** Where a steady pace would be today, and, after two weeks, the date you're really heading for.
- **A Sunday check-in.** You commit to one thing, and on Sunday you answer for it, next to what your files say. One made by mistake can be removed.

## Install

You need Windows and a JDK, version 22 or newer.

```powershell
git clone https://github.com/SwiftFaze/seal.git
cd seal
powershell -ExecutionPolicy Bypass -File scripts\install.ps1
```

This builds Seal, puts it in `%LOCALAPPDATA%\Seal`, adds it to the Start menu, and starts it with Windows (leave that out
with `-NoAutostart`). Open <http://127.0.0.1:4747> and choose your three folders. Run the script again to update.

To turn Seal off, right-click its red icon by the clock and choose **Quit**. `install.ps1 -Uninstall` removes the app and
keeps your data.

## Where things are

| What | Where |
|---|---|
| Database | `%LOCALAPPDATA%\Seal\data\seal.db` |
| Copies of your exports, covers, 14 daily copies of the database | the library folder you choose |
| Log | `%LOCALAPPDATA%\Seal\seal.log` |

The library is not a backup if it sits on the same drive as your music.

Seal has no login. It listens on `127.0.0.1` only and refuses requests that come from other websites. Don't put it behind
a proxy or on a network as it is.

## Develop

```
./mvnw spring-boot:run     # uses ./data
./mvnw verify              # tests, coverage, detekt and ktlint
```

Kotlin, Spring Boot, Thymeleaf with htmx, and SQLite. `domain` holds the rules and knows no framework, `store` the SQL,
`service` the use cases, `web` the pages. `static/contour.js` draws the waveforms. The player comes from
[Starve](https://github.com/SwiftFaze/Starve). Instrument Sans and DM Mono are under the SIL Open Font License
(`static/fonts/OFL-*.txt`).
