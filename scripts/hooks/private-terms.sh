#!/bin/sh
# Prints the private terms that must never enter the repository, one per line: the handle of the
# Instagram test account (read from the Mac's keychain, attributes only, never the password) and
# the lines of the untracked .git/info/private-terms.
git_dir=$(git rev-parse --git-dir)
if [ -f "$git_dir/info/private-terms" ]; then
    grep -v '^[[:space:]]*\(#\|$\)' "$git_dir/info/private-terms"
fi
if [ -x /usr/bin/security ]; then
    /usr/bin/security find-generic-password -s 'FeurStagram Dev Instagram' 2>/dev/null \
        | sed -n 's/^ *"acct"<blob>="\(.*\)"$/\1/p'
fi
