# Release evidence and CI artifact reuse

Both Classic and Next release workflows produce a small Actions artifact named
`classic-release-evidence` or `next-release-evidence` (not a public release asset).
Download this JSON rather than copying full installers back to the development Mac.

The report contains repository, product/version, exact commit and run attempt,
source CI run and artifact IDs/archive SHA-256 digests, each final release asset's
byte size, SHA-256 and SHA-512, and GitHub release/asset IDs. The release job
independently verifies the persisted pinned signature and hashes before publishing;
after publishing, it compares GitHub's server-side SHA-256 and size metadata of
each asset to the exact local CI bytes (without downloading the published assets).
Missing or inconsistent digests fail the job. GitHub's metadata does not expose
SHA-512; that value is computed from the same pre-publication bytes inside CI.

Classic's packaging archive transport is now verified by strict SHA-256 and
safe, bounded extraction, not merely a warning from the download action. Its
download-links job reads published release metadata instead of downloading all
installers again. Next continues to promote only full successful exact-commit
candidate CI from develop/master; native smoke and platform checks remain in that
candidate workflow. These changes do not certify Apple notarization, replace
existing updater trust, or make a locally built ARM fallback equivalent to hosted CI.

If integrity, source identity, release digests or native regression checks are
anomalous, investigate and run a targeted package check; do not silently rebuild or
replace an existing release. A trusted local ARM fallback is tracked separately
from a canceled hosted job and needs exact source and package verification.

## Build-time optimisation

Mainline pushes of the same exact SHA are serialized without canceling running
verification. The second run can reuse the first only when every required job
actually succeeded and all exact artifacts are still available. A failed,
canceled, incomplete or merely reused run is never accepted as a full candidate.
Manual workflow dispatch continues to perform full verification. Screenshot-only
or internal UI README changes no longer schedule a native product build. The
Markdown guides and release notes in the distribution remain in the workflow
trigger scope because they change packaged bytes.

Pinned pnpm dependencies and Electron archives use platform/architecture/lockfile
cache keys; frozen-lockfile install still runs. Rust dependency caches additionally
key on compiler and runner-image identity, without fallback keys for compiled
dependencies. App crate outputs are cleaned before compilation and before cache
save; installer archives, generated renderers, backend runtimes, test profiles,
and signed application bundles are not cached. Cache failure permits a clean
build, never a verification bypass. Full and Lite still have separate staging,
builds and native smoke tests, but share the UI renderer freshly built by that
same job instead of rebuilding it twice more.
