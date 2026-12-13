"""Forces LF on the files that are executed or parsed inside the Linux containers.

A Windows checkout gives them CRLF, which turns `#!/bin/bash` into `#!/bin/bash\r`: the kernel
cannot resolve that interpreter, the launcher dies with "not found", and a command substitution
such as JAVA_HOME="$(jvm-home.sh 21)" silently yields an empty string instead of failing.
"""

import glob
import pathlib
import sys

PATTERNS = (
    "docker/allinone/bin/*.sh",
    "docker/allinone/install-services.sh",
    "docker/allinone/conf/*",
    "docker/allinone/nginx/*",
    "docker/allinone/otel/*",
    "scripts/*.sh",
    "Dockerfile",
    ".dockerignore",
)


def main() -> int:
    changed = []
    for pattern in PATTERNS:
        for name in sorted(glob.glob(pattern)):
            path = pathlib.Path(name)
            if not path.is_file():
                continue
            raw = path.read_bytes()
            if b"\r\n" in raw:
                path.write_bytes(raw.replace(b"\r\n", b"\n"))
                changed.append(name)

    for name in changed:
        print(f"LF   {name}")
    print(f"normalizados={len(changed)}")

    offenders = [
        name
        for pattern in PATTERNS
        for name in sorted(glob.glob(pattern))
        if pathlib.Path(name).is_file() and b"\r\n" in pathlib.Path(name).read_bytes()
    ]
    if offenders:
        print("FATAL: siguen con CRLF: " + ", ".join(offenders), file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
