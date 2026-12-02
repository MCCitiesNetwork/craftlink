<?php
// Checks that the add-on's _data/*.xml says what XenForo actually loaded from it. Run it after
// installing or rebuilding the add-on: it exports the add-on's data from the database the way
// xf-addon:export does, in memory, and compares each file entry by entry. A typo in a hand-written
// file (an unknown attribute, a wrong value) shows up as a difference.
//
// Usage: php dev/data_check.php <forum root, the folder holding src/XF.php>
// Exits non-zero on any difference. Writes nothing.

[$script, $forum] = $argv + [null, null];
if (!$forum || !is_file("$forum/src/XF.php"))
{
	fwrite(STDERR, "Usage: php dev/data_check.php <forum root>\n");
	exit(2);
}

$addOnId = 'MinecraftCitiesNetwork/craftlink';
$dataDir = dirname(__DIR__) . '/upload/src/addons/MinecraftCitiesNetwork/craftlink/_data';

chdir($forum);
require "$forum/src/XF.php";
XF::start($forum);
XF::setupApp('XF\Cli\App');

$addOn = XF::app()->addOnManager()->getById($addOnId);
if (!$addOn || !$addOn->isInstalled())
{
	fwrite(STDERR, "$addOnId is not installed on this forum\n");
	exit(2);
}

$containers = [];
$exported = XF::app()->addOnDataManager()->exportAddOn($addOn, $containers);

// One canonical string per entry, sorted, so attribute order, entry order and whitespace don't count.
function entries(DOMElement $container): array
{
	$entries = [];
	foreach ($container->childNodes AS $child)
	{
		if ($child instanceof DOMElement)
		{
			$entries[] = preg_replace('/>\s+</', '><', trim($child->C14N()));
		}
	}
	sort($entries);
	return $entries;
}

$problems = [];
$checked = 0;
foreach (glob("$dataDir/*.xml") AS $file)
{
	$tag = basename($file, '.xml');
	$ours = new DOMDocument();
	$ours->preserveWhiteSpace = false;
	$ours->load($file);

	$theirs = $exported->getElementsByTagName($tag)->item(0);
	if (!$theirs)
	{
		$problems[] = "$tag.xml: XenForo exports nothing for it; is the file name or root element wrong?";
		continue;
	}

	$want = entries($ours->documentElement);
	$have = entries($theirs);
	foreach (array_diff($want, $have) AS $entry)
	{
		$problems[] = "$tag.xml has an entry XenForo didn't load as written:\n    $entry";
	}
	foreach (array_diff($have, $want) AS $entry)
	{
		$problems[] = "$tag.xml: XenForo holds an entry the file doesn't:\n    $entry";
	}
	$checked++;
}

foreach ($containers AS $tag)
{
	if (entries($exported->getElementsByTagName($tag)->item(0)) && !is_file("$dataDir/$tag.xml"))
	{
		$problems[] = "XenForo holds $tag data for the add-on, but there is no _data/$tag.xml";
	}
}

if ($problems)
{
	echo "FAIL _data doesn't match what XenForo loaded:\n  " . implode("\n  ", $problems) . "\n";
	exit(1);
}
echo "ok   _data matches what XenForo loaded ($checked files)\n";
