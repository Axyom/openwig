# Project: OpenWig Bridge (Patchbay mod)

Starts OpenWig's in-process JSON-RPC server on `127.0.0.1:7778` when Bitwig
starts, so agents (through the MCP server below) can read and edit the open
project. Port of the ASM-patched jar in the old `java_bridge/` folder (Bitwig
6.1.5, removed from this branch; last at tag `python-sdk-final`) to a
Patchbay (BML) mod for Bitwig **6.1.7 on Windows x64 only**: it is built
against 6.1.7's names and no map pack translates from that build.

Status: builds, passes Patchbay's offline check (`PREPARE_OK`, Bitwig 6.1.7,
1 hook, 10 opened members; it requires `preferences-composition-framework`,
which the check prepares with it) and runs in Bitwig 6.1.7 launched through Patchbay
(2026-11-26, see "Live check").

## MCP server

With the mod loaded, Bitwig also serves MCP at `http://127.0.0.1:7779/mcp`
(Streamable HTTP, JSON responses, local connections only). Change the port with
the system property `openwig.mcp.port` or the environment variable
`OPENWIG_MCP_PORT`. The JSON-RPC bridge on port 7778 keeps working.

Tools: `bitwig_methods` (what can be done, by area), `bitwig_call` (run any of
the 146 bridge methods with its params), `bitwig_project` (project summary) and
`bitwig_transport` (playback state). Each call goes through the same dispatch
as port 7778, so every edit is one undo step in Bitwig.

Handwritten on the JDK's HTTP server and Bitwig's own org.json: the official
MCP Java SDK needs Reactor and its own Jackson version, while Bitwig already
ships another Jackson on the same class path.

Other mods can add tools to this server from Bitwig's JVM with
`McpServer.addTool` (compile against this mod's `helper.jar`).

## Access token

Both servers require a token. At its first start the mod writes 256 random bits
(`SecureRandom`, base64url) to `%LOCALAPPDATA%\BML\mods\openwig\auth\token.txt`
(the `auth` resource, a preserved data folder, so the token stays the same across
restarts and updates; the file's ACL grants only your user). Bitwig's log names
the file, never the token. Delete the file and restart Bitwig for a new token.

Read it in PowerShell:

```powershell
$t = (Get-Content "$env:LOCALAPPDATA\BML\mods\openwig\auth\token.txt").Trim()
```

- **MCP (7779)**: `Authorization: Bearer <token>` on every request. A client that
  can only take a URL may use `http://127.0.0.1:7779/mcp?token=<token>`
  instead; that puts the secret in the URL, which clients store and may log or
  show, so use the header whenever the client can send one.
- **JSON-RPC (7778)**: the first frame must be
  `{"jsonrpc":"2.0","id":1,"method":"auth","params":{"token":"<token>"}}`,
  sent within 5 s. The reply is `{"result":{"authenticated":true}}`, then the
  `connected` notification. Anything else gets error `-32001` and the
  connection is closed. The bridge serves one client at a time and drops a
  client that is silent for 30 s, so an idle connection can't hold the port.

### Connecting each client

Claude Code (`--header`, stored in `~/.claude.json`):

```powershell
claude mcp add -s user --transport http openwig http://127.0.0.1:7779/mcp --header "Authorization: Bearer $t"
```

Codex (reads the token from an environment variable):

```powershell
setx OPENWIG_TOKEN $t      # then open a new terminal
codex mcp add openwig --url http://127.0.0.1:7779/mcp --bearer-token-env-var OPENWIG_TOKEN
```

Claude Desktop: custom connectors (Settings, Connectors) are reached from
Anthropic's servers, not from your computer, so they can't see `127.0.0.1`. Use
a local server entry in `claude_desktop_config.json` with
[`mcp-remote`](https://www.npmjs.com/package/mcp-remote) (needs Node.js), which
passes the header:

```json
{
  "mcpServers": {
    "openwig": {
      "command": "npx",
      "args": ["-y", "mcp-remote", "http://127.0.0.1:7779/mcp", "--header", "Authorization:${OPENWIG_AUTH}"],
      "env": { "OPENWIG_AUTH": "Bearer <token>" }
    }
  }
}
```

ChatGPT: developer-mode connectors are also reached from OpenAI's servers, need
a public HTTPS URL and offer only OAuth or no authentication. openwig serves only
`127.0.0.1` and refuses other `Host` names, so ChatGPT on the web can't connect;
use Codex, or any local MCP client that can send a header.

## Mod tools (off by default)

The MCP server can also offer tools to make Patchbay mods. They let a client
write Java that runs inside Bitwig at its next start, so they are off until you
turn them on: in Bitwig, **Settings, Mods, OpenWig Bridge, Mod tools** (through
Patchbay's Framework: Settings, which this mod requires). The change applies at
once; reconnect the client or let it reload its tool list. With Bitwig closed you
can instead add `mod_tools=true` to
`%LOCALAPPDATA%\BML\mods\openwig\settings.properties`. While off, the tools
are not in `tools/list` and calls to them are refused.

| tool | does |
|---|---|
| `mod_docs` | reads Patchbay's modder guide (`docs/sdk/*.md` in the Patchbay install) |
| `mod_write_file` | writes a file of a mod being made (`mod.json`, `src/...`, `README.md`, `package/...`) |
| `mod_read_file` | reads one of those files, or lists them |
| `mod_build` | compiles the mod and runs Patchbay's offline check; returns `PREPARE_OK` or the errors |
| `mod_install` | copies the built mod into Patchbay's `mods` folder; it loads when Bitwig restarts |

They use only Bitwig's own Java: a bundled Eclipse compiler (ECJ 3.44.0, EPL-2.0,
the `ecj` resource, `package/tools/`; Bitwig's Java has no `javac`), Patchbay's
mod kit, and Patchbay's preparer run on a private copy of its loader, so the
runtime a running Bitwig uses is never touched. Sources, builds and the compile
jar (made once from your own `bitwig.jar`, never shipped) are kept in the mod's
`workspace` data folder (`%LOCALAPPDATA%\BML\mods\openwig\workspace`). Only mods
the tools made (marked `.openwig-generated`) can be replaced, never `openwig`
or another installed mod; mod ids, including those in `requires`, must match
`^[a-z][a-z0-9-]{1,40}$`. Set `OPENWIG_PATCHBAY_ROOT` if the Patchbay install
is not found next to the loaded `helper.jar`.

## Security model

- Both servers listen on `127.0.0.1` only and require the token above, compared
  in constant time; without the token file loaded they refuse every client.
- MCP accepts only `Host: 127.0.0.1:<port>` or `localhost:<port>` (DNS
  rebinding) and, from browsers, only the `Origin` `http://127.0.0.1:<port>` or
  `http://localhost:<port>` (other sites, other localhost ports and `null` get 403).
- Anyone with the token can do what the bridge does: edit and save projects,
  write files where bridge methods take a path, and call `debug.*` methods. Keep
  the token like a password. The mod tools, which add code that runs inside
  Bitwig, need the separate opt-in above.

Checked live on 2026-11-29 (Bitwig 6.1.7 through Patchbay, scratch project):
no or wrong token gives 401 on 7779 and an error plus close on 7778; the right
token initializes, lists tools, reads and edits; foreign `Host` and `Origin`
(including other localhost ports and `null`) get 403; mod tools are absent until
`mod_tools=true`; a `requires` id `../..` is refused; an idle 7778 client is
dropped after 5 s (before auth) or 30 s (after), and the next client is served.

## What the patched jar changed (bml-modkit jar-diff, 6.1.5 stock vs patched)

```
ADDED_CLASS OpenwigDocument, OpenwigTransport, com/bitwig/ramona/core/OpenwigUndo,
            com/openwig/bridge/Bootstrap, com/openwig/bridge/DirectAccess
CLASS com/bitwig/flt/app/BitwigStudioMain
  CHANGED_METHOD main([Ljava/lang/String;)V  -> ENTRY   (inserted: Bootstrap.start())
CLASS com/bitwig/flt/document/core/master/oZU
  CHANGED_METHOD <clinit>()V  -> REWRITE                (integrity-check redirect)
JAR_DIFF_DONE added_classes=5 hooks=1 changed_classes=2 needs_review=1
```

How each becomes part of the mod:

| jar change | in this mod |
|---|---|
| `BitwigStudioMain.main` ENTRY | `OpenwigHooks.startBridge`, one `@Hook(at = ENTRY)` |
| `oZU.<clinit>` REWRITE | dropped: Bitwig's engine hashes chunks of `bitwig.jar` on disk, and Patchbay never modifies that file, so the check sees the stock jar without help (no melody heard on 6.1.7, 2026-11-26) |
| added classes | `src/io/github/axyom/openwig/`; `OpenwigUndo` leaves `com.bitwig.ramona.core` (Patchbay refuses classes in Bitwig's packages) and reaches the members it needs through `opens` |

## Porting from 6.1.5 names to 6.1.7

Bitwig renames every obfuscated class and member in each release, and the
same short name is reused by hundreds of unrelated classes. The 6.1.5 bridge
reached about 600 of them through reflection (`getMethod("IYM")`,
`classForName("eY1")`, proxies dispatching on `"IYM"`), which only works on
the build it was written for. The port rewrites all of it as plain Java
against `bitwig.obf.*`, so `javac` and Patchbay's linkage check verify every
name against 6.1.7.

1. **Name map.** FabricMC Matcher's CLI matched the two jars
   (`porting/run_matcher.sh`; 25,958 of 31,665 classes, 387k methods). The 425
   names the old code referenced directly are reviewed in
   `porting/names-6.1.5-to-6.1.7.tsv`, each with its evidence (unique string,
   unique signature, agreeing callers, identical body).
2. **Receivers.** A reflective site names a member but not its class.
   `porting/sites.py` lists every site; the receiver came from the code around
   it, the readable `Api*` wrapper constructors (`ApiPluginDevice(Mv)` and so
   on), and CFR of the 6.1.5 classes. `porting/lookup.py <class> <member>`
   then gives the 6.1.7 name.
3. **Overloads.** Obfuscated classes often hold two methods with the same
   name and parameters but different return types. Each converted cluster was
   checked in the compiled bytecode (`javap -c`) to call the intended one.
4. **Enums** are matched by their stored names (`"DECIBEL"`, `"POST_FADER"`),
   which are readable and identical in both builds, instead of by obfuscated
   field names.

For the next Bitwig version: rerun Matcher, then either repeat step 2 for
changed names or generate a Patchbay map pack from Matcher's output so
Patchbay translates this mod without source changes.

### Reflection that remains, and why

| where | why it stays |
|---|---|
| `deviceScope`: a `java.lang.reflect.Proxy` of `Track` | wraps the public extension-API interface (no Bitwig-internal names) to answer `deviceChain()` with a nested chain and forward every other method |
| `describeGetters` and `debug.atom_methods` | debugging aids that list whatever getters/methods an object has; no names are written in the code |
| `debug.atom_invoke` | invokes a method the caller names, by design |

### 6.1.5 behaviour that changed in the port

| what | 6.1.5 bridge | port |
|---|---|---|
| Convolution impulse reads and `device.load_impulse` | looked up a class name that does not exist in 6.1.5 (`device.MM`; the class is `MM` in the default package), so reads found no impulses and loading failed | uses the impulse component class (`Bsy` in 6.1.7) |
| automation clip loop start/length | named a wrong class for ApiClip's rounding helpers (`anb`, not `anB`), so rounding was skipped | rounds through the same helpers ApiClip uses (`aoP`) |
| `model_interpolation` of automation points | compared the mode's name to an obfuscated field name, so it always said `linear` | reports `hold` for hold points |
| sample `loop_mode` | searched for a public enum getter whose type name starts with `by`; none exists, so it was never read or written | not read or written (same result, without the search) |

These follow what the 6.1.5 code meant to do; none is verified live yet.

## Live check (2026-11-26, Bitwig 6.1.7 through Patchbay, only this mod loaded)

All runs used the unsaved startup project ("New 1") or a scratch copy of it
(`scratch/live617/copy`), opened and closed without saving. Scripts:
`scratch/live_617*.py` (not committed).

- The log shows `[openwig] ... bridge starting on 127.0.0.1:7778`; the port
  answers, `host.version` is 6.1.7, no exceptions from the mod in the log.
- **145 of the 146 methods ran and returned correct results**, read back
  where possible. Highlights beyond the basics: plugin parameters, plugin
  state capture and `.vstpreset` export, VST3 insertion with that state, CLAP
  insertion with a `.clap-preset` state and CLAP state capture, Grid
  add/move/connect/rename/delete, layers create/update/move/delete, bands,
  Drum Machine pads, Sampler sample loading, model fields, Convolution impulse
  loading, native and plugin sidechains, modulator move/parameters/rename,
  notes and audio events, launcher audio/copy/clear, automation targets and
  automation clips, track routing (destination, input source), DAWproject
  export and re-import, native save-copy, opening and closing a project,
  offline render, and every clear/delete operation.
- Not run: `debug.atom_invoke` (calls a method the caller names; diagnostic
  only). VST2 insertion was not exercised: the test project has no VST2
  plugin (the method itself passed with VST3 and CLAP).
- Failures seen during the runs were test-script or setup issues, not the
  port: the template's tracks are named like "Kick/Bass" and `/` is the
  track-path separator; job-status calls need the track address; the audio
  engine was off until `document.activate_audio`, so plugins first reported
  NOT_LOADED; a device's own track is refused as its sidechain source by
  Bitwig (the bridge then returns the unchanged source, as on 6.1.5).
- The owner heard no integrity-check (random pulse) melody with the mod
  loaded (2026-11-26). Still for the owner: undo of a bridge edit from
  Bitwig's UI.

## Building

See `docs/sdk/building.md` in the Patchbay install. JDK 25 (the kit is Java 25
bytecode), `javac --release 21`, compile jar from the 6.1.7 `bitwig.jar`.
`python mods/openwig/build.py` runs steps 1 to 8 into `scratch/patchbay-out/openwig`;
`python build.py --check` adds `loader\prepare-mod.cmd` on that folder.
