// Appealing with a form from Advanced Forms: its questions, a follow-up question and a file.
const { D, sql, check, apiCall, keyOf, launch, pub, userId, errorLogCount, openPage, login, shots, NOTCH, reset, dev, withOptions, linkPlayer, addPunishment, text } = require('./lib');
const { test } = require('@playwright/test');

const mine = `${pub}appeals/`;
const now = Math.floor(Date.now() / 1000);
const PNG = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==', 'base64');

test('A player appeals with a form', async () => {
  test.skip(sql("SELECT COUNT(*) FROM xf_addon WHERE addon_id='Snog/Forms' AND active=1") === '0', 'Advanced Forms is not installed.');
  reset();
  sql("DELETE FROM xf_flood_check WHERE flood_action='mcn_craftlink_appeal'");
  linkPlayer(userId('cl_player'), NOTCH, 'Notch');
  addPunishment(1, { reason: 'Griefing', start_date: now - 100, end_date: now + 86400 * 30 });
  const made = JSON.parse(dev('makeForm', 'CL appeal', JSON.stringify([
    { text: 'Why are you appealing this punishment?', type: 'radio', expected: 'Staff made a mistake\nI have new evidence', error: 'Say why you are appealing.' },
    { text: 'Where is the evidence?', type: 'text', error: 'Say where the evidence is.' },
    { text: 'Rule(s) broken', type: 'text' },
    { text: 'What exact result are you seeking?', type: 'select', expected: 'Full removal\nReduced punishment', error: 'Choose a result.' },
    { text: 'Cake image', type: 'file_upload' },
  ])));
  const [why, where, rule, result] = made.questions;
  sql(`UPDATE xf_snog_forms_questions SET conditional=${why}, conanswer='2' WHERE questionid=${where}`);
  sql(`UPDATE xf_snog_forms_questions SET hasconditional='[${where}]' WHERE questionid=${why}`);
  sql(`UPDATE xf_snog_forms_forms SET active=0 WHERE posid=${made.form}`);
  const threads = sql('SELECT COUNT(*) FROM xf_thread');
  const errorsBefore = errorLogCount();
  const browser = await launch();
  try {
    const player = await openPage(browser), other = await openPage(browser);
    await login(player, 'cl_player');
    await login(other, 'cl_other');
    await withOptions({ mcnCraftlinkAppeals: 1, mcnCraftlinkAppealForm: made.form }, async () => {
      await player.goto(mine);
      await Promise.all([player.waitForNavigation(), player.getByRole('link', { name: 'Appeal', exact: true }).click()]);
      await player.waitForLoadState('networkidle');
      const page = player.url(), field = id => player.locator(`[name="question[${id}]"]`);
      check('the form has a page of its own', page.includes('appeals/create'), true);
      check('it names the punishment', /Griefing/.test(await text(player)), true);
      check('a follow-up question waits', await field(where).isVisible(), false);
      const submit = () => player.locator('form[action*="appeals/create"] button[type=submit]').click();
      await player.evaluate(() => document.querySelectorAll('[required]').forEach(e => e.removeAttribute('required')));
      await submit();
      await player.waitForFunction(() => document.body.textContent.includes('Say why you are appealing.'));
      check('nothing is sent without the required answers', sql('SELECT COUNT(*) FROM xf_mcn_craftlink_appeal'), '0');
      await player.goto(page);
      await player.waitForLoadState('networkidle');

      await player.locator('label', { hasText: 'I have new evidence' }).click();
      await field(where).waitFor({ state: 'visible' });
      await field(where).fill('In <b>the</b> video');
      await field(rule).fill('Griefing & more');
      await field(result).selectOption({ label: 'Reduced punishment' });
      const picture = await player.screenshot();
      const chooser = player.waitForEvent('filechooser');
      await player.locator('.js-attachmentUpload').click();
      await (await chooser).setFiles({ name: 'cake.png', mimeType: 'image/png', buffer: picture });
      await player.locator('.js-attachmentFile[data-attachment-id]').first().waitFor();
      await player.screenshot({ path: `${D}/shots/appeal_form_filled.png`, fullPage: true });
      await Promise.all([player.waitForNavigation(), submit()]);
      const appeal = player.url();
      check('it opens the appeal', /appeals\/\d+\/$/.test(appeal), true);
      check('each answer is under its question', (await player.locator('.mcnCraftlinkAnswers dt').allTextContents()).map(t => t.trim()),
        ['Why are you appealing this punishment?', 'Where is the evidence?', 'Rule(s) broken', 'What exact result are you seeking?', 'Cake image']);
      check('as typed', (await player.locator('.mcnCraftlinkAnswers dd').allTextContents()).slice(0, 4).map(t => t.trim()),
        ['I have new evidence', 'In <b>the</b> video', 'Griefing & more', 'Reduced punishment']);
      const file = await player.locator('.mcnCraftlinkFiles a').getAttribute('href');
      const url = new URL(file, pub).href;
      check('the player can open the file', (await player.request.get(url)).status(), 200);
      check('someone else cannot', (await other.request.get(url)).status(), 403);

      // The bot's copy: the same bytes, straight from the API.
      const bot = { 'XF-Api-Key': keyOf('CraftLink test bot'), 'XF-Api-User': String(userId('cl_other')) };
      const route = `appeals/${appeal.match(/(\d+)\/$/)[1]}`;
      const listed = (await apiCall('GET', `${route}&api_bypass_permissions=1`, null, undefined, bot)).json.appeal.messages[0];
      check('the bot is told about the file', listed.attachments.map(a => [a.name, a.size]), [['cake.png', Number(sql('SELECT file_size FROM xf_attachment_data ORDER BY data_id DESC LIMIT 1'))]]);
      const fileAt = `${pub}api/craftlink/${route}/file&file_id=${listed.attachments[0].id}`;
      const download = await fetch(`${fileAt}&api_bypass_permissions=1`, { headers: bot, redirect: 'manual' });
      const onForum = await (await player.request.get(url)).body();
      check('and gets it as it is', [download.status, download.headers.get('content-type'), Buffer.from(await download.arrayBuffer()).equals(onForum)], [200, 'image/png', true]);
      check('a member who is not staff does not', (await fetch(fileAt, { headers: bot })).status, 403);

      check('nothing was posted', sql('SELECT COUNT(*) FROM xf_thread'), threads);

      // Uploading for a punishment that isn't theirs, at both addresses.
      await other.goto(mine);
      const token = await other.evaluate(() => XF.config.csrf);
      const id = sql('SELECT punishment_id FROM xf_mcn_craftlink_punishment WHERE source_id=1');
      // An address that names some other file must not decide who may upload.
      sql("INSERT INTO xf_attachment (data_id, content_type, content_id, attach_date, temp_hash, unassociated) VALUES (0, 'post', 1, 1, 'cl_test', 0)");
      const otherFile = `file.${sql("SELECT attachment_id FROM xf_attachment WHERE temp_hash='cl_test'")}`;
      for (const address of ['upload', 'UploadAutomated', `${otherFile}/upload`, `${otherFile}/UploadAutomated`]) {
        const reply = await other.request.post(`${pub}attachments/${address}`, { multipart: { _xfToken: token, type: 'mcn_craftlink_message', hash: 'a'.repeat(32),
          'context[punishment_id]': id, upload: { name: 'x.png', mimeType: 'image/png', buffer: PNG } } });
        check(`${address} refuses a stranger`, reply.status(), 403);
      }
      check('and stores nothing', sql(`SELECT COUNT(*) FROM xf_attachment WHERE temp_hash='${'a'.repeat(32)}'`), '0');
      sql("DELETE FROM xf_attachment WHERE temp_hash='cl_test'");

      await shots(player, 'appeal_form_view', appeal, 'cl_player');
      sql('DELETE FROM xf_mcn_craftlink_appeal');
      await shots(player, 'appeal_form', page, 'cl_player');
    });
    check('no JavaScript errors', [player, other].flatMap(p => p.errors), []);
    check('no new server errors', errorLogCount(), errorsBefore);
  } finally {
    await browser.close();
    dev('deleteForm', made.form);
    sql("DELETE FROM xf_mcn_craftlink_link; DELETE FROM xf_mcn_craftlink_punishment; DELETE FROM xf_mcn_craftlink_appeal; DELETE FROM xf_mcn_craftlink_appeal_message; UPDATE xf_attachment SET unassociated=1 WHERE content_type='mcn_craftlink_message'");
  }
});
