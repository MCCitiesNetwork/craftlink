#!/bin/zsh
# Fails if the old product's name appears outside the code and text that import its data.
# Run before every commit: git history is published with the code.
#
# Allowed:
# - the import's own files, and the design docs, which describe the import
# - README.md, for its "Moving from MineSync" section
# - phrases whose key names the import; phrases.xml is generated from phrases.json, which is checked by key
cd ${0:A:h:h}
pattern='nanocode|minesync|ncms_'
allowed='(^docs/superpowers/|^README\.md$|Admin/Controller/Import\.php|Job/ImportLinks\.php|Service/LinkImporter\.php|mcn_craftlink_import\.html|dev/e2e/import\.spec\.js|dev/phrases\.json|_data/phrases\.xml|scripts/scrub-check\.sh$)'
hits=$(git ls-files -co --exclude-standard | grep -Ev "$allowed" | xargs grep -n -i -E "$pattern" 2>/dev/null)
phrase_hits=$(python3 - "$pattern" <<'EOF'
import json, re, sys
pattern = re.compile(sys.argv[1], re.IGNORECASE)
for key, text in json.load(open('xenforo/dev/phrases.json')).items():
    if pattern.search(text) and 'import' not in key.lower():
        print(f'xenforo/dev/phrases.json: {key}: {text}')
EOF
)
hits="${hits}${hits:+${phrase_hits:+
}}${phrase_hits}"
if [[ -n $hits ]]; then echo "FAIL old product named outside the import code:\n$hits"; exit 1; fi
echo "ok   no old product names outside the import code"
