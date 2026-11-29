"""Build the openwig mod (mods/openwig: the bridge, the MCP server and its mod_* tools).

    python build.py [--check] [--release]

Same as python mods/openwig/build.py. --check runs Patchbay's offline check on the
built mod. --release writes scratch/release/openwig-<version>.zip for the GitHub release.
"""
from __future__ import annotations

import importlib.util
from pathlib import Path

REPO = Path(__file__).resolve().parent


def main() -> None:
    spec = importlib.util.spec_from_file_location("build_openwig", REPO / "mods" / "openwig" / "build.py")
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    mod.cli(__doc__, mod.build, mod.check, mod.release)


if __name__ == "__main__":
    main()
