# Changelog

What each version changed is on this repository's GitHub Releases page. What is waiting for the next version is in
[`changelog.d/`](changelog.d), one file per pull request. Nothing has been released yet.

## Versioning

Semantic versioning, worked out at release time from the `bump:` line in each `changelog.d/` file (see
[`changelog.d/README.md`](changelog.d/README.md)).

- `major`: a change that breaks existing worlds, or how players or other mods use this one.
- `minor`: something new.
- `patch`: a fix or internal change with nothing new to use.

The version lives in git tags (`vX.Y.Z`) and GitHub Releases, not here or in `gradle.properties`, whose
`mod_version` stays `0.0.0` and is only replaced while a release is built. Don't add version headings here or edit
`mod_version` by hand.
