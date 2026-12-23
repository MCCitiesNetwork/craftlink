// The {minecraft_name} tag in an Advanced Forms question's default answer: filled in and locked for
// linked members, empty and editable for everyone else. Needs Advanced Forms on the forum.
const { sql, check, launch, pub, userId, errorLogCount, openPage, login, shots, NOTCH, reset, dev, linkPlayer, postWithToken } = require('./lib');
const { test } = require('@playwright/test');

test('The Minecraft name tag in Advanced Forms', async () => {
  test.skip(sql("SELECT COUNT(*) FROM xf_addon WHERE addon_id='Snog/Forms' AND active=1") === '0', 'Advanced Forms is not installed');
  reset();
  const errorsBefore = errorLogCount();
  const questions = JSON.stringify([
    { text: 'What is your in-game name?', defanswer: '{minecraft_name}', error: 'Please enter your name' },
    { text: 'Forum name', defanswer: '{username}' },
    { text: 'Names', defanswer: '{username} is {minecraft_name}', readonly: true },
  ]);
  // Rules a Bedrock player's name breaks: they start with a dot.
  const strict = JSON.stringify([
    { text: 'Name', defanswer: '{minecraft_name}', error: 'Please enter your name', regex: '^[A-Za-z0-9_]{3,16}$', regexerror: 'Not a Minecraft name', type_data: { maxlength: 4 } },
  ]);
  const free = JSON.parse(dev('makeForm', 'CraftLink tag test', questions));
  const paid = JSON.parse(dev('makeForm', 'CraftLink paid tag test', questions, '5'));
  const strictFree = JSON.parse(dev('makeForm', 'CraftLink strict tag test', strict));
  const strictPaid = JSON.parse(dev('makeForm', 'CraftLink strict paid tag test', strict, '5'));
  const player = userId('cl_player');
  linkPlayer(player, NOTCH, 'Notch');
  const browser = await launch();

  const formUrl = made => `${pub}form/${made.form}/select`;
  const box = (page, made, i) => page.locator(`input[name="question[${made.questions[i]}]"]`);
  const state = async (page, made, i) => [await box(page, made, i).inputValue(), await box(page, made, i).evaluate(e => e.readOnly)];
  // Sends the form as a hand-made request would, so a read-only box doesn't matter.
  const send = async (page, made, answers) => {
    sql("DELETE FROM xf_flood_check WHERE flood_action='form'");
    await page.goto(formUrl(made));
    const action = new URL(await page.getAttribute(`form:has([name^="question["])`, 'action'), page.url()).href;
    return postWithToken(page, action, Object.fromEntries(
      Object.entries(answers).map(([i, answer]) => [`question[${made.questions[i]}]`, answer])));
  };
  const storedIn = (made, i) => sql(`SELECT answer FROM xf_snog_forms_answers WHERE questionid=${made.questions[i]} ORDER BY answer_id DESC LIMIT 1`);
  const stored = i => storedIn(free, i);

  try {
    const page = await openPage(browser);
    await login(page, 'cl_player');
    await page.goto(formUrl(free));
    check('a linked member sees their Minecraft name, locked', await state(page, free, 0), ['Notch', true]);
    check('other tags still work and stay editable', await state(page, free, 1), ['cl_player', false]);
    check('the tag combines with other text and tags', await state(page, free, 2), ['cl_player is Notch', true]);
    await shots(page, 'advanced_forms', formUrl(free), 'cl_player');

    await send(page, free, { 0: 'Imposter', 1: 'Changed', 2: 'Imposter' });
    check('a changed name is put back, and other answers are kept', [stored(0), stored(1), stored(2)], ['Notch', 'Changed', 'cl_player is Notch']);
    await send(page, free, { 1: 'Second' });
    check('a left-out name is filled in', [stored(0), stored(1)], ['Notch', 'Second']);

    await send(page, paid, { 0: 'Imposter', 1: 'Changed', 2: 'Imposter' });
    const waiting = JSON.parse(dev('purchaseAnswers', paid.form)) || {};
    check('a paid form keeps the real name while it waits for payment', paid.questions.map(q => waiting[q]), ['Notch', 'Changed', 'cl_player is Notch']);

    sql(`UPDATE xf_mcn_craftlink_link SET minecraft_name='.Steve' WHERE user_id=${player}`);
    await send(page, strictFree, { 0: '.Steve' });
    check("a linked name is accepted even if it breaks the question's own rules", storedIn(strictFree, 0), '.Steve');
    await send(page, strictPaid, { 0: '.Steve' });
    check('and on a paid form, when the payment arrives', [dev('completePurchase', strictPaid.form).split(':')[0], storedIn(strictPaid, 0)], ['payment', '.Steve']);

    sql(`UPDATE xf_mcn_craftlink_link SET minecraft_name='' WHERE user_id=${player}`);
    await page.goto(formUrl(free));
    check('a link whose name is not known yet leaves the box empty and editable', await state(page, free, 0), ['', false]);

    const other = await openPage(browser);
    await login(other, 'cl_other');
    await other.goto(formUrl(free));
    check('an unlinked member gets an empty, editable box', await state(other, free, 0), ['', false]);
    check('also when the tag is combined with text and the question is read-only', await state(other, free, 2), ['', false]);
    await send(other, free, { 0: 'Typed', 1: 'x', 2: 'y' });
    check('what an unlinked member types is kept', stored(0), 'Typed');
    await send(other, strictFree, { 0: '.Bad' });
    check("an unlinked member's answer still has to follow the question's rules", storedIn(strictFree, 0), '.Steve');

    const guest = await openPage(browser);
    await guest.goto(formUrl(free));
    check('a guest gets an empty, editable box', await state(guest, free, 0), ['', false]);

    check('no JavaScript errors', [...page.errors, ...other.errors, ...guest.errors], []);
    check('no new server errors', errorLogCount(), errorsBefore);
  } finally {
    await browser.close();
    for (const made of [free, paid, strictFree, strictPaid]) dev('deleteForm', made.form);
    sql('DELETE FROM xf_mcn_craftlink_link');
  }
});
