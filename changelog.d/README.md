# changelog.d/: one changelog file per pull request

Every pull request that touches `src/` adds one new file here, named after its topic or ticket. Separate files mean
two open pull requests never edit the same lines. Other pull requests don't need one.

CI's `release-gate` job checks that the file is there and well formed. The release workflow reads the files added
since the last `vX.Y.Z` tag, takes the highest `bump:` among them for the next version, and uses their text as the
release notes. It doesn't delete them, commit anything or edit `CHANGELOG.md`: the tag is the record of what
shipped. While `distribution.properties` says `github_releases=disabled`, it only shows what would come next.

## Format

```
bump: minor

### Added
- a thing this pull request adds

### Fixed
- a bug this pull request fixes
```

- First line: `bump: major`, `bump: minor` or `bump: patch`. [`CHANGELOG.md`](../CHANGELOG.md) says what each means.
- Then `### BREAKING`, `### Added`, `### Changed`, `### Fixed` or `### Removed`, with `- ` bullets, written for players.
- `### BREAKING` needs `bump: major`, and `bump: major` needs `### BREAKING`.
