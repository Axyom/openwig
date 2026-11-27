"""Build the OpenWig Agent Patchbay mod (Patchbay docs/sdk/building.md, steps 1-8).

    python mods/openwig-agent/build.py [--check] [--release]

Writes the installable folder to scratch/patchbay-agent-out/openwig-agent. --check
then runs Patchbay's offline check on a folder holding this mod, the OpenWig
Bridge and the frameworks they need. Run alone, it builds the bridge first: this
mod compiles against the bridge's helper.jar (it adds its mod tools to the
bridge's MCP server). --release also writes scratch/release/openwig-agent-<version>.zip.
"""
from __future__ import annotations

import hashlib
import importlib.util
import shutil
import urllib.request
from pathlib import Path

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[1]

_spec = importlib.util.spec_from_file_location("bridge_build", REPO / "mods" / "openwig" / "build.py")
bridge = importlib.util.module_from_spec(_spec)  # the bridge build: paths and the finished-manifest rules
_spec.loader.exec_module(bridge)

WORK = REPO / "scratch" / "patchbay-agent-build"
CHECK = REPO / "scratch" / "patchbay-agent-out"
OUT = CHECK / "openwig-agent"
FRAMEWORKS = ["panel-management-framework", "action-menu-composition-framework", "preferences-composition-framework"]

# Libraries bundled in helper.jar: Maven Central coordinates and the SHA-1 Maven Central publishes for the jar.
# The jars are kept in libs/ (with their licences); a missing one is fetched from Maven Central and checked.
LIBS = [
    ("org.commonmark", "commonmark", "0.33.0", "b9c6dff39b5c048037ddfd1510e9ce37ee119d1e"),
    ("org.commonmark", "commonmark-ext-gfm-tables", "0.33.0", "c3171b9eaac2888a4ccdd5098d9c5dd3ff77ad90"),
    ("org.commonmark", "commonmark-ext-autolink", "0.33.0", "b064a97dc07b9cfaa0cbb68fb0213cce11f41aa1"),
    ("org.nibor.autolink", "autolink", "0.12.0", "917f405aadfe8e315740ffc367b4675a5ff6f2a0"),
]
CENTRAL = "https://repo1.maven.org/maven2"


def libs() -> tuple[Path, ...]:
    jars = []
    for group, artifact, version, sha1 in LIBS:
        jar = HERE / "libs" / f"{artifact}-{version}.jar"
        if not jar.exists():
            url = f"{CENTRAL}/{group.replace('.', '/')}/{artifact}/{version}/{jar.name}"
            print(f"fetching {url}")
            with urllib.request.urlopen(url) as response:
                data = response.read()
            if hashlib.sha1(data).hexdigest() != sha1:
                raise SystemExit(f"{jar.name}: SHA-1 differs from the pinned one, not saved")
            jar.write_bytes(data)
        if hashlib.sha1(jar.read_bytes()).hexdigest() != sha1:
            raise SystemExit(f"{jar}: SHA-1 differs from the pinned {sha1}")
        jars.append(jar)
    return tuple(jars)


def build() -> None:
    """This mod alone; the bridge's helper.jar must be built (bridge.build())."""
    deps = tuple(bridge.BML / "mods" / f / "helper.jar" for f in FRAMEWORKS) + (bridge.OUT / "helper.jar",)
    bridge.build_mod(HERE, WORK, OUT, deps, package=True, libs=libs())
    licences = OUT / "licenses"
    licences.mkdir(exist_ok=True)
    for text in (HERE / "libs").glob("*.txt"):
        shutil.copy2(text, licences / text.name)


def check() -> None:
    for name in FRAMEWORKS:
        shutil.rmtree(CHECK / name, ignore_errors=True)
        shutil.copytree(bridge.BML / "mods" / name, CHECK / name)
    shutil.rmtree(CHECK / "openwig", ignore_errors=True)
    shutil.copytree(bridge.OUT, CHECK / "openwig")
    bridge.offline_check(CHECK)


def release() -> Path:
    """The release ZIP, by the bridge build's rules: the installed folder plus src/ and build.json."""
    return bridge.release(HERE, OUT)


def build_both() -> None:
    bridge.build()
    build()


if __name__ == "__main__":
    bridge.cli(__doc__, build_both, check, release)
