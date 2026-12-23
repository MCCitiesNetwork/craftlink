<?php
// Runs XenForo's real template compiler over the add-on's templates and loads
// every add-on class against real XenForo classes. The classes that extend Advanced Forms are
// skipped when its folder isn't given.
//
// Usage: php dev/check.php <dir containing XF/> [<dir containing Snog/Forms/>]
// Exits non-zero if anything fails.

error_reporting(E_ALL & ~E_DEPRECATED & ~E_USER_DEPRECATED);
ini_set('display_errors', 'stderr');

[$script, $xfSrc, $formsSrc] = $argv + [null, null, null];
if (!$xfSrc || !is_dir("$xfSrc/XF"))
{
	fwrite(STDERR, "Usage: php dev/check.php <dir containing XF/> [<dir containing Snog/Forms/>]\n");
	exit(2);
}

$root = dirname(__DIR__);
$addonRoot = "$root/upload/src/addons";

spl_autoload_register(function ($class) use ($xfSrc, $addonRoot, $formsSrc)
{
	$relative = str_replace('\\', '/', $class) . '.php';

	if (preg_match('#^(.*)/XFCP_(\w+)\.php$#', $relative, $match))
	{
		// XenForo generates these proxies; the parent is the class being extended
		$extended = substr(str_replace('MinecraftCitiesNetwork\\craftlink\\', '', $class), 0, -strlen('XFCP_' . $match[2]));
		class_alias($extended . $match[2], $class);
		return;
	}

	$paths = ["$xfSrc/$relative", "$addonRoot/$relative"];
	if ($formsSrc)
	{
		$paths[] = "$formsSrc/$relative";
	}
	foreach ($paths AS $path)
	{
		if (is_file($path))
		{
			require $path;
			return;
		}
	}
});

// Enough of \XF for the compiler: error messages only. The real class needs a booted app.
if (!class_exists('XF', false))
{
	class CheckPhrase
	{
		public function __construct(public string $name, public array $params = []) {}
		public function render() { return $this->__toString(); }
		public function __toString(): string
		{
			return $this->name . ($this->params ? ' ' . json_encode($this->params) : '');
		}
	}

	class XF
	{
		public static function phrase($name, array $params = []) { return new CheckPhrase($name, $params); }
		public static function string($parts = []) { return implode('', array_map('strval', (array) $parts)); }
		public static function escapeString($value, $type = true) { return htmlspecialchars((string) $value); }
		public static function extendClass($class, $fakeBaseClass = null) { return $class; }
		public static function stringToClass($string, $formatter, $defaultInfix = null) { return $string; }
		public static $debugMode = false;
	}
}

$failures = 0;
$compiler = new \XF\Template\Compiler();
$count = 0;

foreach (glob("$root/dev/templates/*/*.html") AS $path)
{
	$name = basename(dirname($path)) . ':' . basename($path, '.html');
	$count++;
	try
	{
		$compiler->compile(file_get_contents($path));
	}
	catch (\Throwable $e)
	{
		$failures++;
		echo "TEMPLATE $name: " . $e->getMessage() . ' [' . get_class($e) . ']' . PHP_EOL;
	}
}
echo "Compiled $count templates\n";

$iterator = new RecursiveIteratorIterator(new RecursiveDirectoryIterator("$addonRoot/MinecraftCitiesNetwork/craftlink"));
$count = 0;
$skipped = 0;
foreach ($iterator AS $file)
{
	if ($file->getExtension() !== 'php')
	{
		continue;
	}
	$class = str_replace(['/', '.php'], ['\\', ''], substr($file->getPathname(), strlen($addonRoot) + 1));
	if (!$formsSrc && str_contains($class, '\\craftlink\\Snog\\'))
	{
		$skipped++;
		continue;
	}
	$count++;
	try
	{
		if (!class_exists($class))
		{
			$failures++;
			echo "CLASS $class: not found at its expected path\n";
		}
	}
	catch (\Throwable $e)
	{
		$failures++;
		echo "CLASS $class: " . $e->getMessage() . PHP_EOL;
	}
}
echo "Loaded $count classes" . ($skipped ? ", skipped $skipped that need Advanced Forms" : '') . "\n";

echo $failures ? "FAILED: $failures problem(s)\n" : "All checks passed\n";
exit($failures ? 1 : 0);
