# openwig

**Give Claude, ChatGPT or any MCP client real access to Bitwig Studio, far beyond the official controller API.**

[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](https://github.com/Axyom/openwig/blob/master/LICENSE)

Other Bitwig MCP servers go through Bitwig's controller API (or MIDI, or project files), so
they only reach what a hardware controller can: transport, mixer, a page of device knobs.
openwig runs inside Bitwig as a mod and works on the project itself, the way Bitwig's own
editors do. And it can change Bitwig: the client can write and install new mods.

openwig is a mod for the Patchbay mod loader (`mods/openwig`). Inside Bitwig it starts:

- an **MCP server** (`http://127.0.0.1:7779/mcp`): an MCP client can read and edit the
  open project: tracks, devices, plugins, modulators, Grid, clips, notes, automation,
  routing, transport, export and render. Each edit is one undo step.
- **mod tools** on the same server (`mod_docs`, `mod_write_file`, `mod_read_file`,
  `mod_build`, `mod_install`): the client can write, build and install new Patchbay mods,
  with Bitwig's own Java and a bundled Eclipse compiler. Off by default (see below).
- a local JSON-RPC bridge (`127.0.0.1:7778`), the same methods without MCP.

Early alpha. Free and open source (GPL-3.0).

## Requirements

- Bitwig Studio **6.1.7**, Windows x64 (the mod is built against that exact version).
- Patchbay Mod Loader **0.36.0-dev.17** (BML), with its Framework: Settings mod
  (`preferences-composition-framework`, shipped with Patchbay) ticked.

## Install

1. Download `openwig-<version>.zip` from the
   [releases page](https://github.com/Axyom/openwig/releases). Don't unpack it.
2. In Patchbay, go to **Mods**, click **Add Mod...** and pick the ZIP.
3. Start Bitwig through Patchbay.

## Use with Claude, Codex or any MCP client

Both servers need an access token, created at the mod's first start in
`%LOCALAPPDATA%\BML\mods\openwig\auth\token.txt` (readable only by you, kept across
restarts; delete it and restart Bitwig for a new one). With Bitwig running, in PowerShell:

```powershell
$t = (Get-Content "$env:LOCALAPPDATA\BML\mods\openwig\auth\token.txt").Trim()

# Claude Code
claude mcp add -s user --transport http openwig http://127.0.0.1:7779/mcp --header "Authorization: Bearer $t"

# Codex
setx OPENWIG_TOKEN $t      # then open a new terminal
codex mcp add openwig --url http://127.0.0.1:7779/mcp --bearer-token-env-var OPENWIG_TOKEN
```

Claude Desktop: its custom connectors run from Anthropic's servers and can't reach
`127.0.0.1`; add openwig to `claude_desktop_config.json` through `mcp-remote` instead
(`mods/openwig/README.md` has the entry). ChatGPT's connectors also run from OpenAI's
servers and can't send a token header, so ChatGPT on the web can't connect. Other local
clients: Streamable HTTP, that URL and the header `Authorization: Bearer <token>`; one
that takes only a URL can use `http://127.0.0.1:7779/mcp?token=<token>` (the secret is
then stored in the URL, so prefer the header).

**Mod tools** let the client run code it wrote inside Bitwig, so they are off until you
tick **Settings, Mods, OpenWig Bridge, Mod tools** in Bitwig.

**Security model:** local connections only (`127.0.0.1`), a token on every MCP request
and on the first frame of the 7778 bridge, `Host` and browser `Origin` limited to this
server's own address, and the mod tools behind their own opt-in. Anyone with the token
can edit, save and render your projects: keep it like a password.

## Build from source

Needs JDK 25, Patchbay's mod kit, and a compile jar made from your own Bitwig 6.1.7 install
(never committed or shared). `python build.py --release` writes
`scratch/release/openwig-<version>.zip`. `mods/openwig/README.md` has the details.

## The old Python SDK

openwig used to be a Python library for composing Bitwig songs. It ended at PyPI
`openwig==0.1.3`; its last source state is the git tag
[`python-sdk-final`](https://github.com/Axyom/openwig/tree/python-sdk-final).
