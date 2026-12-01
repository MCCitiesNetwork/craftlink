#!/bin/zsh
# Fails if the old product's name appears outside the files that import its data.
# Run before every commit: git history is published with the code.
# README.md is allowed for its "Moving from MineSync" section only.
# phrases.json and the phrases.xml built from it hold the import page's phrases; check new hits there are import phrases.
cd ${0:A:h:h}
allowed='(^docs/superpowers/|^README\.md$|Admin/Controller/Import\.php|Job/ImportLinks\.php|Service/LinkImporter\.php|mcn_craftlink_import\.html|dev/e2e/import\.js|dev/phrases\.json|_data/phrases\.xml|scripts/scrub-check\.sh$)'
hits=$(git ls-files -co --exclude-standard | grep -Ev "$allowed" | xargs grep -n -i -E 'nanocode|minesync|ncms_' 2>/dev/null)
if [[ -n $hits ]]; then echo "FAIL old product named outside the import code:\n$hits"; exit 1; fi
echo "ok   no old product names outside the import code"
