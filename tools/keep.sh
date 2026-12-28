#!/bin/bash
# keep.sh <branch> <files...>: replaces a results branch of this repo with these files.
set -e
b=$1; shift; d=$(mktemp -d); cp -r "$@" $d/; cd $d
git init -q -b $b; git config user.name ci; git config user.email ci@users.noreply.github.com
git add -A; git commit -qm "Results of run $GITHUB_RUN_ID"
for n in 1 2 3; do git push -qf "https://x-access-token:$GH_TOKEN@github.com/$GITHUB_REPOSITORY" $b && exit 0; sleep $((n * 5)); done; exit 1
