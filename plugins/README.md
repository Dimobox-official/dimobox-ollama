# Dimobox plug-in catalog

Only the Dimobox catalog owner may approve and merge an entry into `index.json`.
The Manager accepts catalog entries only when the owner approval, AI review,
review date, AI model, pinned 40-character commit, matching reviewed commit,
archive SHA-256, source, license, and report fields are present.

The store downloads a GitHub archive for that exact commit, verifies its SHA-256,
checks the manifest against the approved catalog, rejects unlisted file types and
oversized packages, and installs the plug-in disabled. An enabled PowerShell
plug-in still runs with the current Windows account's permissions. Neither an AI
review nor owner approval proves that code is safe.

## Owner review flow

1. A contributor opens a plug-in submission issue with a public source repository,
   exact commit, license, and summary.
2. The owner checks that the repository is public and the license is open source,
   downloads the exact proposed commit, reads every source and setup file, and
   runs an AI-assisted review using the checklist in `PLUGIN_STORE.md`.
3. The owner independently checks the AI findings against the actual code. The AI
   report is evidence for review, not an automatic approval.
4. The owner records the review model, date, findings/report link, owner approval,
   exact commit, archive SHA-256, and manifest values in `index.json`, then merges
   the change after review. Do not accept a contributor's self-declared approval.
5. After release, do not change bytes at the approved commit. Any update requires
   a new review, commit, archive hash, and catalog approval.

Protect the `main` branch so only the repository owner/reviewers can merge catalog
changes. Keep the catalog repository public and serve it over GitHub HTTPS.

## Entry fields

Each object in `entries` must contain:

```json
{
  "name": "Example",
  "version": "1.0.0",
  "description": "Short description",
  "owner": "contributor",
  "repo": "example-plugin",
  "source": "https://github.com/contributor/example-plugin",
  "license": "MIT",
  "commit": "40 lowercase hex characters",
  "reviewed_commit": "same 40-character commit",
  "archive_sha256": "64 hexadecimal characters",
  "ai_reviewed": true,
  "ai_model": "Model and version used for review",
  "reviewed_at": "YYYY-MM-DD",
  "review_report": "URL or concise report reference",
  "owner_approved": true,
  "approved_by": "Dimobox"
}
```

Never add a listing before checking the actual files at the pinned commit.
