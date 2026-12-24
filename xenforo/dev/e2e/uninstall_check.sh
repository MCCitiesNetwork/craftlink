#!/bin/zsh
# Run after uninstalling: nothing of this add-on may remain. The forum is five folders up.
E=${0:A:h}
D=${DF:-${E:h:h:h:h:h}}
q() { mariadb --no-defaults -uroot --socket=$D/db.sock xf -N -e "$1" }
left=$(q "SELECT CONCAT('table ', table_name) FROM information_schema.tables WHERE table_schema='xf' AND table_name LIKE 'xf\_mcn\_craftlink\_%'
UNION ALL SELECT CONCAT('alert ', alert_id) FROM xf_user_alert WHERE content_type LIKE 'mcn\_craftlink\_%'
UNION ALL SELECT CONCAT('attachment ', attachment_id) FROM xf_attachment WHERE content_type LIKE 'mcn\_craftlink\_%'
UNION ALL SELECT CONCAT('option ', option_id) FROM xf_option WHERE option_id LIKE 'mcnCraftlink%'
UNION ALL SELECT CONCAT('phrase ', title) FROM xf_phrase WHERE title LIKE 'mcn\_craftlink\_%' OR title LIKE 'api\_scope.craftlink%' OR title LIKE '%mcnCraftlink%'
UNION ALL SELECT CONCAT('scope ', api_scope_id) FROM xf_api_scope WHERE api_scope_id LIKE 'craftlink:%'
UNION ALL SELECT CONCAT('permission ', permission_id) FROM xf_permission_entry WHERE permission_group_id='mcnCraftlink'
UNION ALL SELECT CONCAT('navigation ', navigation_id) FROM xf_navigation WHERE navigation_id LIKE 'mcnCraftlink%'
UNION ALL SELECT CONCAT('widget ', widget_key) FROM xf_widget WHERE definition_id LIKE 'mcn\_craftlink\_%'
UNION ALL SELECT CONCAT('permission heading ', interface_group_id) FROM xf_permission_interface_group WHERE interface_group_id LIKE 'mcnCraftlink%'")
if [[ -n $left ]]; then echo "FAIL left behind:\n$left"; exit 1; fi
echo "ok   nothing left behind"
