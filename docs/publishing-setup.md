# Releases, CurseForge and Nexus

For whoever reviews this and owns the accounts. **Everything is off.** `distribution.properties` says
`github_releases=disabled`, `curseforge_publishing=disabled` and `nexus_publishing=disabled`, and this mod has no page on
either site. No environment, secret or key has been created by the coding agent, and none should be.

## What a merge does today

A push to `main` starts the **Release** workflow. Its `plan` job, which can only read, prints which version would come
next and stops, because releases are off. No release is built, tagged or published. The two upload workflows start after it,
find no release, and stop too. They hold no key, and their own switches are off.

`scripts/test_plan_release.py` checks all of this on every pull request: that each switch is off, that a push to `main`
with these files publishes nothing, and that no job but `publish` could make a release.

## Turn on GitHub releases

One reviewed pull request, changing `github_releases` to `enabled` in `distribution.properties` and the test that says it
is off (`test_every_switch_is_off`, with the one after it).

**Merging that pull request publishes the first release at once**, because `changelog.d/first-release.md` is waiting:
0.1.0. So merge it only when that version should be public. From then on every merge to `main` that brings a new
`changelog.d/` file makes a release by itself.

For each release, `build` runs the normal build and every game test with the release's version, and `publish` puts that
same tested jar on GitHub after checking the plan and the jar's checksum again.

To turn releases off again, set the switch back. Versions that are already public stay public.

## How uploads to CurseForge and Nexus run

1. The **Release** workflow makes a GitHub release on `main`, once releases are on.
2. When it finishes, **CurseForge publish** and **Nexus publish** each start on their own. Their `plan` job
   has no secret. It finds the release that run made, checks the jar and shows what would be sent.
3. If that site is enabled, its `send` job checks everything again and uploads. Once set up, nobody has to do
   anything for a normal release.

The two share nothing at run time. If one fails, the other carries on, and each is retried alone.

A run that made no release does nothing. Pull requests can't start either workflow, and no jar is built in
them: they only pass on the asset that GitHub's own release bot attached to a release on `main`.

What keeps an unattended upload safe:

- **One commit.** Every job runs the commit of `main` that the run started from, not whatever `main` is later.
- **One plan.** `plan` hashes the site's project and file ID, the jar, its version, name, type, notes and
  required mods, and the commit of the publishing code. `send` works it all out again and stops if the hash
  differs, before it uses the credential.
- **A look at `main` now.** Just before that, `send` reads `main` as it is at that moment. It stops unless
  the site is still `enabled`, the project and file IDs are the same, and the workflow and its scripts are
  byte for byte the ones that are running. If `main` can't be read, it stops. It never runs that copy.
- **One upload.** Each upload is recorded as a GitHub deployment before it starts. A version recorded as sent
  is never sent again, and one with an unclear end is never repeated by itself. Of two runs that overlap,
  only the first uploads.
- **The page never goes back.** Nexus uploads run one at a time for the whole page. Whether a file becomes the
  page's version is decided right before sending, from GitHub's releases and from what Nexus lists.

A run that was planned before the publishing code changed can't be re-run. Start a new one by hand.

## Uploads, step 1: two GitHub environments

Settings > Environments. Make both **before** turning a site on: GitHub creates a missing environment by
itself, without any protection.

| Setting | `curseforge` | `nexus` |
| --- | --- | --- |
| Deployment branches and tags | Selected: branch `main` only, no tag rule | the same |
| Required reviewers | one person for the first real send, then none, see below | the same |
| Prevent self-review | on, if the reviewer isn't the account that merges | the same |
| Allow administrators to bypass | off | off |
| Environment secret | `CURSEFORGE_TOKEN` | `NEXUSMODS_API_KEY` |

- Store each value only as that environment's secret. A repository or organization secret of the same name
  would be readable by other workflows.
- **Required reviewers are for the first real send only.** Keep one until a first run has worked on that site,
  then remove the rule, so that normal releases go out by themselves. With it, every release would wait for a
  person. What still guards an upload then: the branch rule above, the protected `main`, the reviewed pull
  request that turned the site on, and the checks under "How uploads to CurseForge and Nexus run".
- While there is a reviewer, choose an account that coding agents don't use. An agent that acts as the reviewer
  could approve its own upload.
- **Protect `main`** (pull requests with a review that coding agents can't give themselves). This matters most:
  whoever can change `main` can change what is sent.
- Environments named `curseforge-record` and `nexus-record` appear after the first upload to each site. They
  only hold the upload history, need no secret, and nothing waits on them.

## Uploads, step 2: the smallest credential each site offers

Neither site documents a key limited to one project or to uploading, so treat both as able to do whatever
their account can. The environment is what limits them here.

- **CurseForge:** an API token from the author site, <https://authors.curseforge.com/account/api-tokens>.
- **Nexus Mods:** the account's personal API key, from its API keys page.

Give this repository its own token where the site allows several, so it can be revoked alone. Which steps see
them: the CurseForge token reaches only the upload step. The Nexus key reaches the step before the upload,
Nexus's own action, and the step after it. No step has both a site's credential and the GitHub token.

What each job may do on GitHub:

| Job | Permissions | Secret |
| --- | --- | --- |
| both `plan` jobs | `contents: read` (CurseForge also `deployments: read`) | none |
| CurseForge `send` | `contents: read`, `deployments: write` for the upload history | `CURSEFORGE_TOKEN` |
| CurseForge `settle` | `contents: read`, `deployments: write` | none |
| Nexus `send` | the same | `NEXUSMODS_API_KEY` |
| Nexus `settle` | `contents: read`, `deployments: write` | none |

Actions are pinned to full commits. Nexus's action is `Nexus-Mods/upload-action` at
`63b8e77630af2d367f4c5bb27a5f5f926485d427` (November 23, 2026). Its published bundle was read against its
source: it contacts only `api.nexusmods.com` and the upload addresses that API hands out. The bundle was not
rebuilt from source. Read the changes again before moving the pin.

Don't use debug logging in the Nexus workflow. The action writes its request headers, key included, as debug
lines. GitHub masks secrets, and the job also stops before using the key while debug logging is on.

## Uploads, step 3: make the page and turn the site on

GitHub releases have to be on first, because uploads only pass on a GitHub release. The account's owner makes each page
by hand. Then one reviewed pull request per site changes only that site's lines in `distribution.properties` and the test that
says it is off:

- **CurseForge**, only after its moderators approve the project: `curseforge_project_id` and
  `curseforge_project_slug` from the project's own page, and `curseforge_publishing=enabled`. For each
  version its owner uploaded there by hand, first run the workflow with that version and `found` set to `sent`.
- **Nexus:** `nexus_mod_id` from the page's address, `nexus_file_id` from the API File ID behind the "Advanced"
  option on the page's Files tab, and `nexus_publishing=enabled`. Nexus only gives a file ID once the first file has been
  uploaded by hand. A wrong ID stops the run, because it has to belong to that page.

A site can't be enabled while any of its lines is blank. Neither page needs a required mod: Dynamic Dimensions and Bad
Packets are inside the jar, and the checks refuse a jar that names Dynamic Dimensions without carrying it. Credit both on the
page, as `META-INF/licenses/THIRD_PARTY_NOTICES.txt` does.

Nexus refuses "additional archives inside the mod structure". The libraries inside this jar are jars themselves, so
its scan may hold the file back. If it does, ask its support, and don't repack the jar. Nexus also asks for its AI tags:
its [AI policy](https://help.nexusmods.com/article/180-ai-policy-changes-2026) says which.

Merging such a pull request sends nothing by itself, since it makes no release. The next release is the first one offered. To
send an existing version, run the workflow by hand on `main` with `send` on, after a first try with `send` off.

On both sites a sent file becomes public without another step here: on Nexus after its virus scan, on CurseForge
after its moderators approve it. Nexus's API has no way to hold a file back. CurseForge's has one,
`isMarkedForManualRelease` in `scripts/curseforge_release.py`, and it is off so that releases need no routine work.
While a reviewer is set, the `plan` summary shows what is about to go: version, jar sha256, release type and
required mods.

## When something goes wrong

| What happened | What to do |
| --- | --- |
| A check failed, or CurseForge refused the upload | Fix the cause and run that workflow by hand with `send` on. Nothing was kept. |
| Nexus: refusal, timeout or lost answer | The run asks Nexus for about 75 seconds whether the version arrived. If it did, the run finishes it. If not, it is recorded as unknown, because the file may still appear, and **nothing more is sent to the page, newer versions included**. Run it again later: once Nexus lists the file, that run records it and sends nothing. |
| Nexus: the file never appears | Look at the Files tab, "Advanced" and processing files included, no sooner than the next day. If it isn't there, run the workflow with `found` set to `not-sent`. The version can then be sent again; the run still asks Nexus first. |
| Nexus: file there, changelog or requirements missing | Run it again. It adds only what is missing. |
| CurseForge: timeout or lost answer | CurseForge can't be asked, so the version is blocked. Look at the project's Files page, processing files included, then run the workflow with `found` set to `sent` or `not-sent`. After `not-sent` it can be sent again. |
| A version is already on the site | It is skipped, or the run stops if the jar differs. An earlier version is never replaced, archived or deleted. To correct a release, make a new version. |

To stop everything, set the site to `disabled` on `main`, or revoke its key on the site. That also stops a run
that is waiting or about to send, because it reads `main` again. An upload that has already begun isn't stopped.

## What has and hasn't been proven

Proven offline in CI, with made-up credentials: which events and releases count, the exact file, a changed plan,
a switched-off or changed `main`, repeats, lost answers, late arrivals, refusals, runs that overlap in every order
their steps can mix, releases sent out of order, and Nexus's real action against a pretend Nexus.

Only real runs can prove that the credentials work, that Nexus accepts the file ID, how soon it lists a new version,
that CurseForge accepts the metadata, that GitHub queues waiting runs as documented, and that the rules above are
set as written. If GitHub ever ran two at once, the upload record would still stop the second.

Nexus's API documents no key that would make a repeated upload harmless, no answer for a duplicate version, and no
list of unfinished uploads. That is why an unclear upload waits for Nexus or for a person.
