import os
import sys

import debs

USAGE = "usage: pkg install|reinstall <name...> | upgrade | search <term> | list"


def main(argv):
    root = os.environ.get("PREFIX", debs.PREFIX)
    command, names = (argv[0], argv[1:]) if argv else ("", [])
    names = [n for n in names if not n.startswith("-")]
    installed = debs.read_installed(root)
    if command == "list":
        for name, version in sorted(installed.items()):
            print(name, version)
    elif command == "search" and names:
        for name, record in sorted(debs.load_index().items()):
            if names[0] in name or names[0] in record.get("Description", ""):
                print(f"{name} {record['Version']} - {record.get('Description', '')}")
    elif command in ("install", "add", "reinstall") and names:
        if command == "reinstall":
            for name in names:
                installed.pop(name, None)
            debs.write_installed(root, installed)
        try:
            debs.install(names, root, debs.load_index())
        except KeyError as missing:
            sys.exit(f"pkg: unknown package {missing}")
    elif command in ("upgrade", "update"):
        index = debs.load_index()
        stale = [n for n, v in installed.items() if n in index and index[n]["Version"] != v]
        for name in stale:
            installed.pop(name)
        debs.write_installed(root, installed)
        if stale:
            debs.install(stale, root, index)
        print(f"{len(stale)} package(s) upgraded")
    else:
        sys.exit(USAGE)


if __name__ == "__main__":
    main(sys.argv[1:])
