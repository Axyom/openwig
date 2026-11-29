# AGENTS.md

Guidance for coding agents working in this repository.

## What this is

openwig (GitHub `Axyom/openwig`, public): a mod for the Patchbay mod loader (BML) that
lets Claude, ChatGPT or any MCP client see and edit the open Bitwig Studio project.

- `mods/openwig/`: mod id `openwig`. In-process JSON-RPC bridge on `127.0.0.1:7778` plus
  an MCP server on `http://127.0.0.1:7779/mcp` (`McpServer.java`, Streamable HTTP, JSON
  responses, local only). Edits run on Bitwig's event queue, one undo step each.
- Access: both servers require the token from `OpenwigAuth.java` (`auth` preserved
  resource, `%LOCALAPPDATA%\BML\mods\openwig\auth\token.txt`, never logged). MCP takes
  `Authorization: Bearer <token>` (or `?token=`) and checks `Host`/`Origin` against its own
  address; 7778 wants `{"method":"auth","params":{"token":...}}` as the first frame within
  5 s and drops clients idle for 30 s. Live tests read the token from that file.
- Mod tools on the same MCP server: `ModTools.java` registers `mod_docs`,
  `mod_write_file`, `mod_read_file`, `mod_build` and `mod_install` (`McpServer.addTool`);
  `ModBuilder.java` builds and installs mods with Bitwig's own Java, a bundled ECJ
  (`package/tools/ecj-3.44.0.jar`, EPL-2.0, keep its NOTICE and about file), Patchbay's
  kit, and Patchbay's preparer on a private loader copy. Their files live in the mod's
  `workspace` resource (a preserved data folder). They are off by default: the
  `mod_tools` setting (`MOD.settings()`), shown as a checkbox in Bitwig's Settings (Mods
  page) through `OpenwigSettings.java` and Framework: Settings, which the mod therefore
  requires; with Bitwig closed, `mod_tools=true` in
  `%LOCALAPPDATA%\BML\mods\openwig\settings.properties` does the same.
- `porting/` holds the tools that ported the old 6.1.5 bridge to 6.1.7 names (FabricMC
  Matcher output, lookups, name tables); keep them for the next Bitwig version.

Targets Bitwig **6.1.7, Windows x64 only**, Patchbay 0.36.0-dev.17. The old Python SDK
and Java bridge ended at tag `python-sdk-final` (PyPI 0.1.3); there is no Python
scripting API any more. `PROJECT_EDITING_PLAN.md` is history of that design, not current work.

## Commands

```powershell
python build.py --release              # the mod + scratch/release/openwig-<version>.zip
python build.py --check                # the mod + Patchbay's offline check (prepare-mod.cmd)
python mods/openwig/build.py [--check] [--release]   # the same
```

Builds need JDK 25 (`C:\Program Files\Eclipse Adoptium\jdk-25.0.5.8-hotspot`), the Patchbay
install (`%LOCALAPPDATA%\Programs\BML-0.36.0-dev.17-windows`, its `modkit/`), and
`scratch/bitwig617-compile.jar`, made by `bml-modkit compile-jar` from the local Bitwig
install. Patchbay's modder guide is `docs/sdk/building.md` in its install.

CI (`.github/workflows/ci.yml`) cannot build the mod (no Bitwig jar on GitHub runners): it
byte-compiles the repo's Python build scripts and validates `mod.json` / `build.json`.
`.github/workflows/release.yml` publishes the `pypi-moved/` stub on tags `pypi-v*` only
(PyPI trusted publishing is bound to that filename and the `pypi` environment). Mod
releases use tags `v*` and a GitHub release with the mod's ZIP.

## Constraints

- **Version lock.** `mod.json` has `built_against.bitwig_version` and `mod.version`. Bump
  deliberately, never automatically.
- **CFR, not javap.** Inspect Bitwig classes with CFR 0.152 and existing decompiled sources
  under `scratch/decomp*/` first; do not dump raw `javap -c` bytecode (a short `javap -c`
  check of one overload is fine).
- **Never commit Bitwig code**: no Bitwig jars, no compile jar, no decompiled Bitwig sources,
  no Patchbay install files. They live in `scratch/` (gitignored) only.
- Never modify `C:\Program Files\Bitwig Studio` or the Patchbay install folder; build into
  `scratch/`.
- Live work uses a disposable project: several bridge methods wipe or close projects.
