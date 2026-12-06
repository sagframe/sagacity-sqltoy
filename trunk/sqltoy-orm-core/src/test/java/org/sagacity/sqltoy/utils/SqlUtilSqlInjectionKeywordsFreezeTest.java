package org.sagacity.sqltoy.utils;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.model.SqlInjectionLevel;

/**
 * 冻结 SQL 注入关键字表:getter 返回拷贝、setter 防御拷贝写入,外部改槽位不能换掉内部引用
 */
public class SqlUtilSqlInjectionKeywordsFreezeTest {

	@BeforeEach
	@AfterEach
	public void restoreDefaults() {
		SqlUtil.restoreDefaultSqlInjectionKeyWords();
	}

	@Test
	public void getterReturnsDefensiveCopy() {
		Pattern[] first = SqlUtil.getSqlInjectionKeyWords();
		Pattern[] second = SqlUtil.getSqlInjectionKeyWords();
		assertNotSame(first, second, "每次get应返回新数组拷贝");
		first[0] = Pattern.compile("(?i)\\bshould_not_leak\\b");
		Pattern[] afterMutate = SqlUtil.getSqlInjectionKeyWords();
		assertFalse(afterMutate[0].pattern().contains("should_not_leak"), "改getter返回槽位不得影响内部表");
	}

	@Test
	public void setterStoresDefensiveCopy() {
		Pattern custom = Pattern.compile("(?i)\\bdrop\\s+table\\b");
		Pattern[] input = new Pattern[] { custom };
		SqlUtil.setSqlInjectionKeyWords(input);
		input[0] = Pattern.compile("(?i)\\bshould_not_replace\\b");
		assertTrue(SqlUtil.isSqlInjection(SqlInjectionLevel.SQL_KEYWORD, "drop table staff_info"),
				"setter写入后自定义正则应生效");
		assertFalse(SqlUtil.isSqlInjection(SqlInjectionLevel.SQL_KEYWORD, "should_not_replace x"),
				"改传入数组槽位不得覆盖内部表");
	}

	@Test
	public void setterRejectsNullOrEmpty() {
		assertThrows(IllegalArgumentException.class, () -> SqlUtil.setSqlInjectionKeyWords(null));
		assertThrows(IllegalArgumentException.class, () -> SqlUtil.setSqlInjectionKeyWords(new Pattern[0]));
		assertThrows(IllegalArgumentException.class,
				() -> SqlUtil.setSqlInjectionKeyWords(new Pattern[] { null }));
	}

	@Test
	public void restoreDefaultResetsBuiltinTable() {
		SqlUtil.setSqlInjectionKeyWords(new Pattern[] { Pattern.compile("(?i)\\bonly_custom\\b") });
		assertTrue(SqlUtil.isSqlInjection(SqlInjectionLevel.SQL_KEYWORD, "only_custom"));
		SqlUtil.restoreDefaultSqlInjectionKeyWords();
		assertFalse(SqlUtil.isSqlInjection(SqlInjectionLevel.SQL_KEYWORD, "only_custom"));
		assertTrue(SqlUtil.isSqlInjection(SqlInjectionLevel.SQL_KEYWORD, "drop table x"),
				"恢复默认后内置关键字校验应仍可用");
	}
}
