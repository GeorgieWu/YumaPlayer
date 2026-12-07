# Upstream integration: 2026-12-07

Compared the fork's `ci-build` (`28ffc806`) with upstream `origin/main` (`6cfe42b2`), starting from their common base, `d9638bcb`. The upstream batch contains 49 commits.

- **Scaffold:** Keep the upstream blur controls for both main and search capture; exclude the embedded login WebView from both sources.
- **Downloads:** Keep the cache hit ahead of Spotify matching. A cache hit clears any stale resolver failure for that ID. Upstream failure classification includes the download queue, repository, per-track UI, batch summary, and explicit retry—not just the resolver.
- **Login:** Resolve DataSyncId and verify the account from request-local auth. Commit WebView context with the verified login rather than modifying the active account during lookup. A late WebView ID can still recover a lookup that failed to find one, whether it arrives during the request or just after the missing-ID error.
- **Region:** Default new selections to US. Preserve the saved “follow system” choice and explicit country codes. Spotify transfer's request-level `US/en` search locale is independent of this setting.
- **Playback:** Generated PoTokens are temporary and scoped to a session and video. They can be shared by playback and prefetch without replacing manual configuration or changing the stream-cache fingerprint. Google Video 403 recovery invalidates only the failed video's generated token. The generator still uses the session token during engine setup and for manual extraction.
- **Updates:** Keep upstream sheet presentation, but resolve the effective channel, release feed, and fallback links through the fork's update source on `ci-build`. Upstream channel choices remain intact in non-fork builds.

Application changes flow through `main` as described in the [branch guide](../development/DEVELOPMENT_GUIDE.md#6-keep-fork-features-in-main). The build and update configuration is documented in `docs/development/FORK_CI.md` on `ci-build`.
