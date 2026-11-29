#!/bin/sh
set -eu

if [ ! -d /srv/gretljobs.git ]; then
    git init --initial-branch=main /tmp/job-source
    cd /tmp/job-source
    git config user.name 'GRETL Demo'
    git config user.email 'demo@example.invalid'
    cp -R /demo/gretljobs/. .
    git add -A
    git commit -qm 'Lokale GRETL-Demos'
    git switch -qc feature/branch-only
    cp -R /demo/branch-only/. .
    git add -A
    git commit -qm 'Zusätzlicher Branch-Job'
    git switch -q main
    git clone -q --bare /tmp/job-source /srv/gretljobs.git
fi
exec git daemon --reuseaddr --export-all --strict-paths --base-path=/srv /srv/gretljobs.git
