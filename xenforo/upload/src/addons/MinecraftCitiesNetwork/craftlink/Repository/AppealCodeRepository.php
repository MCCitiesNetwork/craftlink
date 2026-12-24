<?php

namespace MinecraftCitiesNetwork\craftlink\Repository;

use MinecraftCitiesNetwork\craftlink\Entity\LinkCode;
use XF\Db\AbstractAdapter;
use XF\Db\DuplicateKeyException;
use XF\Mvc\Entity\Repository;
use XF\PrintableException;
use XF\Util\Ip;

/**
 * The short codes ban screens show. A player types one on the Appeals page, which swaps it for a
 * link code. Short codes can be guessed, so only that page takes them, and it limits wrong ones.
 */
class AppealCodeRepository extends Repository
{
	public const TABLE = 'xf_mcn_craftlink_appeal_code';
	public const ATTEMPT_TABLE = 'xf_mcn_craftlink_code_attempt';
	/** No look-alikes, and no vowels to spell words with. */
	public const ALPHABET = 'BCDFGHJKMNPQRTVWXY3479';
	public const LENGTH = 8;
	public const LIFETIME = 1800;
	/** Long enough to sign up and confirm. */
	public const LINK_LIFETIME = 3600;
	/** How many wrong codes an address may type in how many seconds. */
	public const LIMITS = [300 => 8, 1800 => 16];

	/**
	 * The player's code with a fresh half hour, or a new one.
	 *
	 * @return string as players type it, such as KXWT-4H7R
	 */
	public function issue(string $uuid, string $name, int $apiKeyId): string
	{
		$db = $this->db();
		$known = 'SELECT code FROM ' . self::TABLE . ' WHERE minecraft_uuid = ? AND expiry_date > ?';
		$row = ['minecraft_name' => $name, 'api_key_id' => $apiKeyId, 'expiry_date' => \XF::$time + self::LIFETIME];

		for ($try = 1; ; $try++)
		{
			$code = $db->fetchOne($known, [$uuid, \XF::$time]);
			if ($code)
			{
				$db->update(self::TABLE, $row, 'code = ?', $code);
				break;
			}
			$db->delete(self::TABLE, 'minecraft_uuid = ?', $uuid);
			$code = $this->random();
			try
			{
				$db->insert(self::TABLE, ['code' => $code, 'minecraft_uuid' => $uuid] + $row);
				break;
			}
			catch (DuplicateKeyException $e)
			{
				// Another server asked for this player at the same moment, or the code is taken.
				if ($try === 3)
				{
					throw $e;
				}
			}
		}

		return substr($code, 0, 4) . '-' . substr($code, 4);
	}

	/**
	 * Swaps a typed code for a link code, and uses it up.
	 *
	 * @return LinkCode|null null when it is wrong or has expired
	 * @throws PrintableException when this address has typed too many wrong ones
	 */
	public function exchange(string $typed, string $ip): ?LinkCode
	{
		$db = $this->db();
		$address = $this->address($ip);
		// Counted before it is looked at, so that many sent at once can't all pass the limit.
		$db->insert(self::ATTEMPT_TABLE, ['ip' => $address, 'attempt_date' => \XF::$time]);
		$attempt = $db->lastInsertId();
		foreach (self::LIMITS AS $seconds => $limit)
		{
			$count = $db->fetchOne('SELECT COUNT(*) FROM ' . self::ATTEMPT_TABLE . ' WHERE ip = ? AND attempt_date > ?', [$address, \XF::$time - $seconds]);
			if ($count > $limit)
			{
				$db->delete(self::ATTEMPT_TABLE, 'attempt_id = ?', $attempt);
				throw new PrintableException(\XF::phrase('mcn_craftlink_appeal_code_limit'));
			}
		}

		$code = strtoupper(preg_replace('/[\s-]+/u', '', $typed) ?? '');
		$linkCode = strlen($code) === self::LENGTH && strspn($code, self::ALPHABET) === self::LENGTH ? $this->swap($code) : null;
		if ($linkCode)
		{
			$db->delete(self::ATTEMPT_TABLE, 'attempt_id = ?', $attempt);
		}
		return $linkCode;
	}

	protected function swap(string $code): ?LinkCode
	{
		return $this->db()->executeTransaction(function (AbstractAdapter $db) use ($code)
		{
			$row = $db->fetchRow('SELECT * FROM ' . self::TABLE . ' WHERE code = ? AND expiry_date > ? FOR UPDATE', [$code, \XF::$time]);
			if (!$row)
			{
				return null;
			}
			$db->delete(self::TABLE, 'code = ?', $code);

			/** @var LinkRepository $links */
			$links = $this->repository('MinecraftCitiesNetwork\craftlink:LinkRepository');
			return $links->createCode($row['minecraft_uuid'], $row['minecraft_name'], (int) $row['api_key_id'], self::LINK_LIFETIME, true);
		});
	}

	/** Removes expired codes and old wrong attempts. */
	public function cleanUp(): void
	{
		$this->db()->delete(self::TABLE, 'expiry_date <= ?', \XF::$time);
		$this->db()->delete(self::ATTEMPT_TABLE, 'attempt_date <= ?', \XF::$time - max(array_keys(self::LIMITS)));
	}

	protected function random(): string
	{
		$code = '';
		for ($i = 0; $i < self::LENGTH; $i++)
		{
			$code .= self::ALPHABET[random_int(0, strlen(self::ALPHABET) - 1)];
		}
		return $code;
	}

	/** The address wrong codes are counted for: a whole IPv6 /64, because one home has all of it. */
	protected function address(string $ip): string
	{
		$binary = (string) Ip::convertIpStringToBinary($ip);
		if (strlen($binary) !== 16)
		{
			return $binary;
		}
		// An IPv4 address written as IPv6 shares its first half with every other one.
		return str_starts_with($binary, str_repeat("\0", 10) . "\xff\xff") ? substr($binary, 12) : str_pad(substr($binary, 0, 8), 16, "\0");
	}
}
