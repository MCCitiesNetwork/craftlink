<?php

namespace Tests\Feature;

use MinecraftCitiesNetwork\craftlink\Helper\MinecraftHead;
use MinecraftCitiesNetwork\craftlink\Helper\MinecraftId;
use Tests\TestCase;

/** Head image addresses: the chosen service, except that Bedrock players skip the ones that only know Java accounts. */
class MinecraftHeadTest extends TestCase
{
	private const JAVA = '069a79f4-44e9-4726-a5be-fca90e38aaf5';
	private const BEDROCK = '00000000-0000-0000-0009-01f4d1cbe0d5';

	public function test_a_java_player_gets_the_chosen_service(): void
	{
		$this->setOption('mcnCraftlinkHeadSource', 'crafatar');

		$this->assertSame('https://crafatar.com/avatars/069a79f444e94726a5befca90e38aaf5?size=32&overlay',
			MinecraftHead::url(self::JAVA, 16));
	}

	public function test_a_bedrock_player_gets_mc_heads_instead_of_crafatar_or_minotar(): void
	{
		foreach (['crafatar', 'minotar'] AS $source)
		{
			$this->setOption('mcnCraftlinkHeadSource', $source);

			$this->assertSame('https://mc-heads.net/avatar/0000000000000000000901f4d1cbe0d5/32',
				MinecraftHead::url(self::BEDROCK, 16), $source);
		}
	}

	public function test_a_custom_address_is_used_for_bedrock_players_too(): void
	{
		$this->setOptions(['mcnCraftlinkHeadSource' => 'custom', 'mcnCraftlinkHeadCustom' => 'https://heads.example/{uuid_dashed}/{size}.png']);

		$this->assertSame('https://heads.example/' . self::BEDROCK . '/32.png', MinecraftHead::url(self::BEDROCK, 16));
	}

	public function test_only_uuids_whose_first_half_is_zero_are_bedrock(): void
	{
		$this->assertTrue(MinecraftId::isBedrock(self::BEDROCK));
		$this->assertFalse(MinecraftId::isBedrock(self::JAVA));
		$this->assertFalse(MinecraftId::isBedrock('00000000-0000-0001-0009-01f4d1cbe0d5'));
	}
}
