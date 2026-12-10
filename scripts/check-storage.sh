#!/bin/sh
set -eu

for directory in /media /media/downloads/incomplete /media/downloads/completed /media/movies /media/shows /data; do
    if ! probe="$(mktemp "$directory/.media-importer-check.XXXXXX")"; then
        echo "The importer user $(id -u):$(id -g) cannot write to $directory." >&2
        exit 1
    fi
    rm -- "$probe"
done

probe="$(mktemp /media/shows/.media-importer-check.XXXXXX)"
trap 'rm -f -- "$probe" "$probe.link"' EXIT
if ! ln -- "$probe" "$probe.link"; then
    echo 'The TV library volume does not support hard links. Use a hard-link-capable filesystem for TV imports.' >&2
fi
echo 'Media and database directories are writable.'
