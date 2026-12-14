<div align="center">

<img src="../docs/img/logo.png" width="96" alt="patchtree">

# patchtree

Read a merge request on an E Ink tablet. Follow a changed line into its file, write a reply offline and check the revision before sending it.

[![ci](https://github.com/danilrwx/patchtree/actions/workflows/android-ci.yml/badge.svg)](../.github/workflows/android-ci.yml)
[![android](https://img.shields.io/badge/android-8.0%2B-3DDC84?logo=android&logoColor=white)](#the-app)
[![kotlin](https://img.shields.io/badge/Kotlin-Compose-7F52FF?logo=kotlin&logoColor=white)](build.gradle)
[![release](https://img.shields.io/github/v/release/danilrwx/patchtree?filter=android-v*&label=release)](#releases)

[What it does](#what-it-does) · [The app](#the-app) · [Quick start](#quick-start) · [Access](#access) · [Releases](#releases) · [Verification](#verification)

</div>

## What it does

- **One inbox per account.** On launch, patchtree opens the review inbox for the last selected account. Tap **Accounts** to switch accounts or add GitLab Self-Managed or github.com. Pick a project, paste a matching URL or enter a number inside the project.
- **Two sides of a change.** A deleted line opens the old path at the merge base. An added line opens the new path at HEAD. Context lines let you choose either side.
- **Offline reading.** Open a saved review from Recent. Its overview, diff, discussions and previously opened files live on the device.
- **Explicit delivery.** Close the editor to keep a draft. After a push, choose a new line yourself or convert the draft into a general comment. Sending requires confirmation and a fresh HEAD check.

## The app

The native Kotlin and Material 3 app targets BOOX Go 10.3, compact readers and phones. Code starts at 13 sp below 600 dp and 15 sp on wider displays. Aa controls size, theme and diff highlighting independently. Swipe a toolbar sideways to reach additional actions.

Try **Demo** without credentials. Open Rename parser, choose Diff to read the first patch. Tap Read, follow its definition and go back. Expand the discussion, start a reply and close it with ×. Return to the overview, tap Force-push and choose a new line for the draft. Demo writes only check the revision locally.

Tap a line number to comment on one line. Drag up or down along the numbers and release to comment on a range within one diff hunk. The starting column selects the old or new version. Scroll on the code itself. Tap an identifier to look up its definition. The source opens at the selected SHA. Further taps in the full file build a history. Back restores the last file and scroll position.

**Projects** shows starred repositories and up to five recent repositories from your review history. Search runs on the server after a short pause. Use **Next** to load the next 30 results. The inbox, repository review lists, project directory and opened reviews are cached for five minutes. **Refresh** bypasses the timer. Previously loaded lists remain available if a refresh fails.

**Diff** shows one continuous list. Tap a file header to collapse or expand it. Generated files start collapsed. The checkbox in each header and in **Files** controls the same local viewed mark. With **Aa → Reading code → Collapse viewed files** enabled (default), marking a file collapses it and clearing the mark expands it. Turn this off to keep marking and folding independent. You can reopen a viewed file without clearing its mark.

Choose **Full file** to load unchanged lines at the current revision. Tap **Diff** to return. **Context** fills an individual gap and **To end of file** reveals the tail. The file list icon next to **Aa** opens the searchable tree full screen. The menu also folds all files and can hide equal-length replacement groups whose text matches after removing whitespace.

For GitLab and GitHub, **Commits** opens a read-only diff at a selected commit. Back returns to the commit list. Select **Diff** to resume the full review. **Link** in the symbol sheet copies a link to the source line at the selected revision.

With GitLab writes enabled, **Add to review** saves a comment as a GitLab draft after confirmation. **Finish review** lists server drafts including those created elsewhere. Add an optional summary and choose a verdict. One confirmation publishes the displayed batch, posts the summary and sends the verdict in sequence. Check GitLab before retrying an interrupted submission. Local drafts stay on the device until sent. **Edit** inserts an editable suggestion on new-side lines.

**Filter** in the tree hides extensions, deleted files and viewed files. Folder checkboxes apply to matching files, including descendants in collapsed subfolders. Raster images show both available revisions on demand, with an 8 MiB download limit per image and downsampling for large bitmaps.

GitLab draft comments for the current revision appear alongside their lines. You can edit or delete them there and in **Finish review** at the bottom of the overview. **View** renders Markdown locally. Tap **On GitLab** or **On GitHub** to send the draft to that provider for formatting. This does not publish the comment.

The inbox loads added and removed line counts in one GraphQL query per page. The file list counts lines in each complete patch. Missing totals stay blank.

### Code highlighting

Choose a local monospaced TTF or OTF under **Aa → Code font**. Ligatures depend on the font. **Palettes → YAML** accepts Base16 and Base24 hex entries and saves one custom palette.

Open **Aa → Palettes** to search and preview the 202 Base16 and Base24 palettes from patchtree. The default GitHub light and dark palettes use blue accents, green additions and red deletions. Selecting a palette enables colour mode. **Auto** follows the light, system or OLED setting. **Diff appearance** controls the background and change markers. **Syntax · Tree-sitter** independently selects colour, font weight or monochrome. Choose **Mono** there to disable parsing while keeping the diff colours. Both settings persist across restarts.

Choose **Aa → Tab width** for tab stops every 2, 4 (default) or 8 columns. This changes presentation only. In **Weight** mode, **Italic comments** toggles italic comments independently.

Tree-sitter runs locally on ARM64. The reader parses the old and new sides of each diff separately. It also highlights source files, suggestions and fenced Markdown code with a recognized language. Missing context in a partial diff can affect the result. Unsupported files or inputs above two million UTF-16 code units stay readable as plain text.

### File-first navigation

Opening a diff starts local indexing for its active file. Choose **⋮ → File symbols** to browse declarations. Tap an identifier to highlight it and see available destinations or comment on the line. The panel reports the current stage and package file count. A bundled ARM64 helper runs Go's parser and type checker locally. It reads source from stdin and emits positions for the active file only. It never builds or runs the reviewed code. No repository clone or full-project index is needed.

- For JS, TS, C and C++, a current Android System WebView runs the same packaged compilers as the extension, one job at a time. Only bundled scripts run. Selecting an unresolved identifier can load relative imports and local headers at the same revision.
- The reader compares the source line with the diff and translates the selected character offset to a UTF-8 byte column. The cache keeps each account, project, request, SHA and path separate.
- If a tapped local Go symbol is unresolved, the reader automatically checks up to 32 Go files from the same directory at that SHA, with a four-million-character budget for the combined input. The reader sends no code to an external indexing service.
- For a qualified Go name, the reader checks the selected package at the same SHA. It follows imports within the current module and sibling modules whose paths match the repository layout. It reads up to 32 files or four million characters and stops early for a matching top-level declaration. Platform build tags and custom module replacements are not fully resolved. Incomplete packages can have missing or ambiguous definitions. The fallback lists declaration names as candidates. Text search works without an index.

For standard packages and built-ins, patchtree fetches source files from the Go GitHub repository using the toolchain or Go version in go.mod. For other public modules, tap **Load from proxy.golang.org** to request the displayed module and version. Public downloads use HTTPS without account credentials. Module archives are limited to 32 MB. The app reads source files only and does not verify go.sum. Private module proxies are unsupported.

Public source files, declaration locations and file indexes are shared across repositories by module path and version. References from the reviewed file stay specific to its revision. Clear the global cache and indexes in **Aa** to remove shared data.

Each destination opens at its declaration and gets its own local index. Tap another name to continue, or go back to restore the previous position. Choose **Find in file** from the menu for text search.

**Aa → Interface size** scales controls and text to 75%, 85% (default), 100% or 115%. The code font has a separate size setting.

**Aa → Reading code → Pages** turns one page per vertical swipe in the diff and source views. Choose how much of the previous page stays visible (20%, 25% by default, or 30%). ONYX readers default to page turns. Other devices default to continuous scrolling. Switch modes in the ⋮ menu.

**Aa → Keep screen on** keeps the display awake while patchtree is visible. This is enabled by default.
In **Aa → Landscape mode**, choose **Auto**, **Standard** or **Compact**. Auto uses the standard layout on BOOX and tablets and the compact layout on phones. Switch directly from ⋮ in a landscape diff or source file. The choice persists on this device and leaves portrait unchanged. Compact mode removes side padding in landscape. Horizontal scrolling is available only when visible code exceeds the viewport.

On phones, the **Description**, **Commits** and **Diff** tabs slide out of view as you scroll down. Scroll up to bring them back at any position. They stay visible on BOOX and tablets with a smallest width of at least 600 dp.

Swipe from the screen edge to reveal Android navigation in the diff and source views. Use vertical swipes to turn pages in paging mode.

In split mode a new or deleted file spans both columns. Discussions stay on their own side. Turn off **Highlight changes within lines** to hide word changes in the diff. Suggestions keep their own word highlights.

Use **⋮ → Compare side by side** or **Aa → Compare revisions → Side by side** for synchronized columns. The left column opens definitions and comments on the base version, the right on the head version. You can combine this with either file mode.

Choose **Aa → Files in diff → One at a time** or **⋮ → One file at a time** in a diff to read one file at a time. Use the header arrows to change files or tap the counter to open the file list. Choose **Show all files** to return to the continuous diff. The app remembers the mode on this device.

Tap a section header to fold it. The overflow menu folds or expands all sections and switches between line wrapping and horizontal scrolling. The Files button opens the file picker from the diff. The inbox shows the account that opened each review.

The reader shares active indexing jobs between screens and reuses the four most recent file indexes in memory. Saved indexes include partial package results and their warnings. Reopening the same file at the same SHA in the same review can restore these results after a restart. Choose **Rebuild index** in the tags panel to retry missing files.

The review cache holds up to 256 MiB across accounts. Name indexes have a separate 16 MiB budget. Clearing either leaves progress and drafts intact. Signing out deletes the connection key and token. To remove local work too, use Delete data before signing out. Code and drafts use app-private storage with Android backup disabled. Only credentials receive additional Keystore encryption.

## Quick start

Use Go 1.26 or newer, JDK 17, Node.js 22, CMake, Ninja, Python 3.12 and curl. Linux ARM64 hosts also need Clang and GNU binutils for the Android build. Then set ANDROID_HOME to an Android SDK installation. The wrapper selects Gradle 8.10.2.

```sh
npm ci
make indexers
cd android
sdkmanager "platforms;android-35" "build-tools;35.0.0" "platform-tools" "ndk;27.2.12479018"
(cd ../tools/code-index && go test ./...)
./gradlew testDebugUnitTest assembleDebug
adb install -r build/outputs/apk/debug/patchtree-debug.apk
```

The first build downloads pinned Tree-sitter sources listed in `../shared/grammars/sources.json`, reads queries from `../shared/queries` and verifies the SHA-256 digests. Run `python3 syntax/build.py host` before JVM tests to exercise the parser on the build host. The default APK targets arm64-v8a. Use `./gradlew -PwithoutGo assembleDebug` for other architectures with local name search and plain code. The app ID is `dev.inkpatch`. The minimum SDK is 26. The app talks directly to each provider over HTTPS. All credentials are entered on the device.

## GitLab OAuth

Register a public GitLab OAuth application with redirect URI `dev.inkpatch://oauth/gitlab`.
Enable `read_api` for reading and `api` for review actions. In **Accounts**
choose GitLab, enter the HTTPS origin, select **Sign in with GitLab** and
paste the Application ID. Leave Patchtree running while authorizing in the
browser. Patchtree uses PKCE and stores rotating credentials with Android Keystore.
The PAT option remains available.

## Access

**Review** lists requests assigned to you. **Mine** lists your open requests, including drafts. Each tab has its own cache. Open a request and choose **Reviewers** to search project members and add or remove a reviewer. GitHub filters collaborators on the current page.

**CI** shows GitLab MR pipelines or GitHub Actions runs for the current head. Select a run to inspect jobs and open logs in a browser. GitLab supports new MR pipelines, retrying failed or canceled jobs, and individual job actions. GitHub supports reruns and same-repository workflow dispatch without custom inputs. Both providers support canceling active runs. Actions require confirmation. For GitHub Actions grant Actions read or write as needed.

For GitHub, choose **Sign in with GitHub** and enter the displayed code at [github.com/login/device](https://github.com/login/device) on any device. The OAuth app requests `repo`, which includes write access to public and private repositories. The write checkbox limits actions in Patchtree only. Use a fine-grained PAT for narrower permissions. Local builds enable device login when you set `PATCHTREE_GITHUB_CLIENT_ID` to a public OAuth client ID with device flow enabled. Android CI and release builds use the same repository variable as the extension.

Start with read access. Enable “Enable review writes, reviewer management and CI” when connecting only if the token grants the corresponding write permission. The checkbox records your choice. Provider checks still apply and a restricted token can receive a denial.

| Provider | Read | Send |
| --- | --- | --- |
| GitLab Self-Managed | Enter a root HTTPS origin and a PAT with [read_api](https://docs.gitlab.com/security/tokens/access_token_scopes/). | Use the api scope for [discussions](https://docs.gitlab.com/api/discussions/) and [approvals](https://docs.gitlab.com/api/merge_request_approvals/). Approval availability depends on the instance and project. |
| GitHub | Choose the owner and repositories on a fine-grained PAT. Allow [Pull requests](https://docs.github.com/en/rest/pulls/pulls) and [Contents](https://docs.github.com/en/rest/repos/contents) read. Add [Commit statuses](https://docs.github.com/en/rest/commits/statuses) read for CI. Metadata read is included. | Change [Pull requests to write](https://docs.github.com/en/rest/pulls/reviews#create-a-review-for-a-pull-request). Applying a suggestion creates a commit and requires Contents write access to the source repository. |

A GitHub fine-grained PAT covers one resource owner. Organizations can require approval, restrict token lifetime or block PATs. Check [organization policy and token limitations](https://docs.github.com/en/authentication/keeping-your-account-and-data-secure/managing-your-personal-access-tokens). A token cannot grant repository permissions its owner lacks.

Device authorization exchanges codes at github.com. GitHub API requests send the access token only to api.github.com. A GitLab connection uses its configured origin. Redirects are rejected. Comments render locally with no remote embeds. Each connection has its own Android Keystore AES-GCM key. Never put a PAT in a URL, a build variable or an issue.

## Releases

[CI](../.github/workflows/android-ci.yml) runs Go and JVM tests and uploads an ARM64 debug APK.

1. Set `versionName` and `versionCode` in [`version.properties`](version.properties). Use a new `X.Y.Z` name and a code greater than every published Android version code.
2. Merge that change into `main` and run the [Android release workflow](../.github/workflows/android-release.yml) on `main`. Supply notes for the first release. For later releases, leave the notes blank to generate them from the previous Android tag.

Set repository secrets `PATCHTREE_ANDROID_KEYSTORE_BASE64`, `PATCHTREE_ANDROID_STORE_PASSWORD`, `PATCHTREE_ANDROID_KEY_ALIAS` and `PATCHTREE_ANDROID_KEY_PASSWORD`. Set the repository variable `PATCHTREE_ANDROID_CERT_SHA256` to the expected lowercase certificate digest without separators. Keep the same signing key across releases.

The workflow builds an unsigned release, signs it with apksigner, checks the certificate digest and creates an `android-vX.Y.Z` GitHub release for the selected commit. The APK release does not replace the latest browser extension release. Download `patchtree.apk` and `sha256sums.txt` from an [Android release](https://github.com/danilrwx/patchtree/releases?q=android-v) and run `sha256sum -c sha256sums.txt`. A debug installation uses a different signing key.

## Verification

The JVM suite exercises synthetic responses for both providers, including pagination, incomplete patches, thread coordinates, permission scenarios, revision changes and rejected foreign origins. It checks disk persistence, source-side consistency and Unicode position records. The Go tests cover same-name methods, imported selectors and built-ins. It makes no production requests.

| Environment | Status |
| --- | --- |
| Linux ARM64 | JVM tests, debug and unsigned release builds. Android resource packaging used an x86-64 aapt2 under QEMU. |
| Android emulator | Pending. Check 320, 360, 390 and wide portrait dp, large system fonts, IME and hardware keyboard, Back restoration and offline restart. |
| Android phone, 1272 × 2800 at 560 dpi | Manual demo checks covered the inbox, inline and full discussion, Markdown, soft keyboard, restart, force-push, manual reattachment, local confirmation and chained jumps to both Run methods with Back restoration. |
| Physical BOOX | Go 10.3, Android 12. Checked a 181-file MR, file navigation and Go definitions. Further checks include 13 and 15 sp, all three diff modes on light and OLED, refresh behavior and large diffs. |

### Current limits

- Drafts are saved separately by revision, line and discussion. Closing and reopening a draft restores the cursor. By default comments, descriptions and preview use native CommonMark rendering with tables and strikethrough. Links display their destination and images stay local as alt text.
- GitHub uses REST review comments with GraphQL thread status when available. The CI field combines commit status and up to 100 check runs. GitHub comment writes conservatively require repository push permission. GitLab supports root-hosted instances and uses merge permission as a conservative gate for resolving discussions.
- The server can omit patches. The reader flags missing content and count mismatches. Large diffs still need on-device profiling.
- A write with an unknown outcome blocks another attempt until you check the server and acknowledge the result in the overview. Some endpoints allow only a preflight SHA check.
- No live provider writes or release publication have been tested.
