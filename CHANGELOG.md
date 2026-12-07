# Changelog

## Latest
- Cloudflare "Verify you are human" checks now pass: the browser reports the real WebView version and no longer sends the app-name header.
- Settings: the Blocking card lays out long labels above their buttons.
- Tabs: up to 3 pages open at once, shown as cards under the toolbar. Links that open a new window become tabs, Back closes a tab that has no history, and the tab list is in the toolbar. The open pages come back after a restart (Settings → Reopen last page).
- Safer updates: the app reads the newest GitHub release, checks the download (SHA-256) and installs it only when it is signed with the same key as the installed app. Releases are signed with a private key that is not stored in the repository. **Uninstall the old version once** before installing this one.
- Web pages can no longer open local files (file:// and content://) or use the start-page link scheme, and the page bridge validates what scripts send.
- Downloads and updates show progress, write to a temporary file and clean up on failure; background work stops when the app closes.
- Option to reopen the last page on start; stronger ad hiding rules.
- App backups are off; builds target Android 15 (API 35).
- The toolbar no longer opens just because the cursor is over a site header: push the cursor against the top edge. Moving down, Back or Down on the remote closes it.
- Ad and popup blocking with a per-site pause and an updatable filter list.
- Continue watching: resume prompt and a start-page row.
- Phone media page (play/pause, seek, speed, fullscreen) and TV media keys.
- Sync now also carries settings and the continue-watching list.

## 2.x
- Browser for TV with mouse and button modes, Desktop/Tablet/Phone site versions, bookmarks, history, downloads and files.
- Phone as a remote: QR pairing, trackpad, D-pad mode, text field with Go, scroll strip, mute and volume.
- Video fullscreen prompt.
- Firebase sync with an ID per device: merge or replace.
- In-app updates from GitHub releases.
- Adjustable screen-edge margin (overscan) in steps of 0.1% with corner-arc guide.
- English and Georgian; more languages by adding a `values-XX/strings.xml` file.
