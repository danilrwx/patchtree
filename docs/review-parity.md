# Review screens

Both clients start with a full-width request list. Select a request to open its overview.
Use **Description**, **Commits** and **Diff** to switch views. Discussions appear below CI in **Description**, ordered by their first message.
The overview shows who approved the request and whether you approved it. **Approve** and **Revoke approval** change only your own decision after confirmation. Neither action publishes drafts. GitHub may deny a dismissal if your account lacks permission.
On an open GitLab MR, posting a comment, publishing a review, requesting changes or approving adds you to the reviewers. Your own MRs, unpublished drafts and approval withdrawals are excluded. If GitLab denies the assignment, the submitted review stays published.
Both overviews include GitLab system notes or GitHub issue events. **Events** hides them without affecting discussion counts.
The comment count includes individual messages. The unresolved count only includes
threads that can be resolved and remain open.

| Area | Android | Browser extension |
| --- | --- | --- |
| Projects | Starred and recent repositories, server search, cached pages | Starred and recent repositories, server search |
| Recent projects | Up to five from local review history | Up to five from the selected server’s local history |
| Reading | Cached reviews can open offline | Recent overviews, threads and opened diffs have a read-only offline fallback |
| Direct links | Open a request in the app | The toolbar opens a standalone diff on a request page |
| Review | Review drafts and finish below the diff | Finish below the embedded diff or from the standalone toolbar |
| GitLab CI | Inspect stages and manage jobs | Inspect stages and manage jobs |
| Review progress | Filter files changed since review and optionally advance after marking a file | Same |
| Discussions | Filter by participation, mentions, unresolved threads or bots and toggle reactions | Same |
| Request details | Change draft status, labels and assignees | Same |
| Job logs | Read GitLab and GitHub job output on demand | Same |

Project pages contain up to 30 server results. Recent projects already on the first
page of starred repositories appear only once. Loading another page requires a tap or click.
