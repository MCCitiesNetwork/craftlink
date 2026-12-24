#!/bin/zsh
# Clears and reseeds only this add-on's test data. The forum is five folders up.
E=${0:A:h}
D=${DF:-${E:h:h:h:h:h}}
mariadb --no-defaults -uroot --socket=$D/db.sock xf -e "
DELETE FROM xf_mcn_craftlink_link; DELETE FROM xf_mcn_craftlink_link_code; DELETE FROM xf_mcn_craftlink_job;
DELETE FROM xf_mcn_craftlink_reported; DELETE FROM xf_mcn_craftlink_mapping; DELETE FROM xf_mcn_craftlink_server; DELETE FROM xf_mcn_craftlink_server_instance;
DELETE FROM xf_mcn_craftlink_punishment; DELETE FROM xf_mcn_craftlink_punishment_sync;
DELETE FROM xf_mcn_craftlink_action; DELETE FROM xf_mcn_craftlink_appeal; DELETE FROM xf_mcn_craftlink_appeal_message; DELETE FROM xf_mcn_craftlink_appeal_vote;
DELETE FROM xf_mcn_craftlink_appeal_code; DELETE FROM xf_mcn_craftlink_code_attempt;
DELETE FROM xf_mcn_craftlink_vote; DELETE FROM xf_mcn_craftlink_vote_total; DELETE FROM xf_mcn_craftlink_voter;
DELETE FROM xf_error_log WHERE message LIKE 'CraftLink%';
DELETE FROM xf_flood_check WHERE user_id IN (SELECT user_id FROM xf_user WHERE username IN ('cl_player','cl_other','admin'))"
cd $D/www; DF=$D php $E/seed.php; DF=$D php $E/rebuild.php
