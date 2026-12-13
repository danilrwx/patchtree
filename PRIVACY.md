# Privacy policy

patchtree is a diff viewer that runs entirely in your browser. It has no
backend: there is no patchtree server, no account, no analytics and no
telemetry. Nothing about you or your code is sent to the author of this
extension or to any third party.

## What the extension stores

Everything is kept by the browser on your own machine:

| Data | Where | Why |
|---|---|---|
| OAuth credentials and access tokens for GitLab / GitHub | `chrome.storage.local` (local only, never synced) | to read diffs and post your review actions on your behalf |
| Appearance settings — theme, fonts, sizes, tab width, inline/side-by-side, file tree width | `chrome.storage.sync` | to keep the viewer looking the way you set it |
| Unsent comments, replies and review summaries | Extension local storage | Restore unfinished work after reopening a request |
| Recently opened inbox descriptions, discussions and diffs | Extension Cache Storage, up to 30 entries | Read the last saved revision without a connection |
| Code navigation indexes for commits whose symbols you inspect | Extension Cache Storage (local only, reused for 30 days) | to reuse definition and reference lookups after reload |
| Up to four module archives and 64 Go library entries | Extension Cache Storage, reused for one day | Reuse public Go sources by version |
| Up to four repository source snapshots used for indexing | Extension Cache Storage (local only, reused for one day) | to share the download between indexers |
| Recent requests and selected server | `chrome.storage.local` | to reopen up to 60 requests per server in the inbox |
| Review progress — which files you marked viewed, your last position in a diff | `chrome.storage.local` and GitLab’s own browser-local viewed IDs for GitLab MRs | so a reload picks up where you left off |

You can clear all of it at any time by removing the extension, or wipe tokens
from the ⚙ menu → **Access tokens**. Use **Sign in with OAuth… → Disconnect**
to remove the local OAuth session for a host.

## Where data goes

Requests go to the server selected in the inbox or the host of the current diff
and its API, such as `gitlab.example.com` with `/api/v4` and `/api/graphql`, or
GitHub's `github.com`, `api.github.com` and `codeload.github.com`. They are used
to:

- list starred repositories, search projects by the text you enter and load review requests with change counts
- read reviewers, pipeline stages and jobs, and apply reviewer and CI changes you confirm
- exchange OAuth codes and refresh OAuth credentials when you use OAuth;
- fetch file contents when you expand hidden lines or open a full file;
- download a repository snapshot when signed in and you click a supported
  symbol or select a language under **Code index**. The bundled indexer
  processes it in your browser;
- render markdown through the platform's own markdown endpoint;
- read discussions, and post the comments, suggestions, resolutions and reviews
  you submit.

Your access token is sent only to the host it was entered for. Go navigation can
fetch standard library sources from api.github.com and raw.githubusercontent.com.
For external modules, Patchtree asks before fetching an uncached archive from
proxy.golang.org. The proxy receives the module path and version. These
requests omit credentials. Sources are cached locally and parsed as data. All code, WebAssembly grammars, fonts and theme data ship inside the
extension package — nothing is downloaded and executed at runtime.

## What is never collected

No browsing history, no page content outside the review you opened, no
personal details, no usage statistics, no crash reports. The extension cannot see tabs
other than the diff page it renders (and, when you click its toolbar icon, the
URL of that tab in order to open the corresponding `.diff`).

## Source and contact

patchtree is open source under the Apache License 2.0:
<https://github.com/danilrwx/patchtree>. Questions and reports go to the
[issue tracker](https://github.com/danilrwx/patchtree/issues).
