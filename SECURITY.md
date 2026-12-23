# Security policy

## Reporting a vulnerability

Please do not open a public issue. Use **Security → Report a vulnerability** on the GitHub repository to send
a private report with the affected version, the impact and steps to reproduce. You should get a first answer
within a week. Fixes are released for the latest minor version and credited unless you prefer otherwise.

## What the SDK protects against

| Threat | Protection |
|---|---|
| Network attacker | HTTPS required, including every redirect the SDK follows |
| Corrupted or swapped file | SHA-256 from the metadata, checked after the download and before installing |
| Compromised update server or CDN | The APK must be signed by the installed app's identity |
| Another app modifying the download | The file is copied to private storage and verified there |
| Token leakage | Custom headers never leave the update URL's origin and are never logged |
| Downgrade | Only higher version codes are offered; Android enforces this too |

SHA-256 only shows that a file matches the metadata. Someone who controls the metadata can change both, so it
does not establish authenticity. The signing certificate does.

## What it does not protect against

- A stolen app signing key.
- A compromised server that withholds updates, or offers an older genuine release that is still newer than
  the installed one.
- Rooted or otherwise compromised devices.
- After the SDK has resolved redirects, the system's `DownloadManager` performs the transfer. If the server
  redirects that second request, the SDK cannot check the new target; the file is still fully verified.

## Recommendations

- Keep the app signing key offline or in a dedicated signing service, never on the update server.
- Enable `setRequireChecksum(true)`.
- Never ship permanent secrets in an app; anyone can extract them. Use `setHeaderProvider` with short-lived,
  user-bound tokens, or short-lived download URLs.
- Never enable `setAllowInsecureHttp` in production.
