package org.sagacity.sqltoy.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Collections;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.config.model.SqlToyResult;

/**
 * processSql 结构裁剪矩阵金标准:锁定优化前 {@code #[]} / 空集合 / blank / 悬挂 and-or /
 * {@code @blank} 的 SQL 与参数形态。
 */
public class ProcessSqlStructureMatrixTest {

	@Test
	public void hashBlockMatrixNullEmptyBlankPresent() {
		String sql = "select * from t where 1=1 #[and a=:a] #[and b=:b]";
		assertCase("both-present", sql, names("a", "b"), new Object[] { "1", "2" }, new String[] { "a=?", "b=?" },
				new String[0], 2);
		assertCase("a-null", sql, names("a", "b"), new Object[] { null, "2" }, new String[] { "b=?" },
				new String[] { "a=?" }, 1);
		assertCase("a-empty-list", sql, names("a", "b"), new Object[] { Collections.emptyList(), "2" },
				new String[] { "b=?" }, new String[] { "a=?" }, 1);
		assertCase("a-blank-keeps", sql, names("a", "b"), new Object[] { "", "2" }, new String[] { "a=?", "b=?" },
				new String[0], 2);
		assertCase("all-null", sql, names("a", "b"), new Object[] { null, null }, new String[] { "where 1=1" },
				new String[] { "a=?" }, 0);
	}

	@Test
	public void danglingAndOrAfterStrip() {
		String sql = "select * from t where 1=1 #[and a=:a] #[and b=:b]";
		SqlToyResult onlyB = SqlConfigParseUtils.processSql(sql, names("a", "b"), new Object[] { null, "B" }, "mysql");
		assertFalse(onlyB.getSql().toLowerCase().matches("(?s).*where\\s+and.*"), onlyB.getSql());
		assertTrue(onlyB.getSql().contains("b=?"), onlyB.getSql());
	}

	@Test
	public void nestedParenGroupStrip() {
		String sql = "select * from t where 1=1 and ( #[a=:a] or 1=1 )";
		SqlToyResult r = SqlConfigParseUtils.processSql(sql, names("a"), new Object[] { null }, "mysql");
		assertFalse(r.getSql().contains("( and"), r.getSql());
		assertFalse(r.getSql().contains("( or"), r.getSql());
		assertTrue(r.getSql().contains("1=1"), r.getSql());
	}

	@Test
	public void atBlankInsideHash() {
		String sql = "select * from t where 1=1 #[@blank(:flag) and flag=:flag]";
		SqlToyResult present = SqlConfigParseUtils.processSql(sql, names("flag"), new Object[] { "Y" }, "mysql");
		SqlToyResult blank = SqlConfigParseUtils.processSql(sql, names("flag"), new Object[] { "" }, "mysql");
		SqlToyResult nil = SqlConfigParseUtils.processSql(sql, names("flag"), new Object[] { null }, "mysql");
		assertTrue(present.getSql().contains("flag=?"), present.getSql());
		assertTrue(blank.getSql().contains("flag=?"), blank.getSql());
		assertFalse(nil.getSql().contains("flag=?"), nil.getSql());
		assertEquals(1, present.getParamsValue().length);
		assertEquals(1, blank.getParamsValue().length);
		assertEquals(0, nil.getParamsValue().length);
	}

	@Test
	public void emptyArraySameAsNullForInBlock() {
		String sql = "select * from t where 1=1 #[and id in (:ids)]";
		SqlToyResult byNull = SqlConfigParseUtils.processSql(sql, names("ids"), new Object[] { null }, "mysql");
		SqlToyResult byEmpty = SqlConfigParseUtils.processSql(sql, names("ids"), new Object[] { new Object[0] },
				"mysql");
		assertFalse(byNull.getSql().contains("id in"), byNull.getSql());
		assertEquals(normalize(byNull.getSql()), normalize(byEmpty.getSql()));
	}

	@Test
	public void loopSizeMatrix() {
		String sql = "select * from t where id in (#[@loop(:ids, ':ids[i]', ',')])";
		SqlToyResult s1 = SqlConfigParseUtils.processSql(sql, names("ids"), new Object[] { Collections.singletonList(9) },
				"mysql");
		SqlToyResult s2 = SqlConfigParseUtils.processSql(sql, names("ids"), new Object[] { Arrays.asList(9, 8) },
				"mysql");
		// @loop 拼接模式内联元素值,以归一化 SQL 区分 size(不强制 ?)
		assertNotEquals(normalize(s1.getSql()), normalize(s2.getSql()));
		assertTrue(s1.getSql().length() < s2.getSql().length(), s1.getSql() + " | " + s2.getSql());
	}

	@Test
	public void loopNullSameStructureAsEmpty() {
		String sql = "select * from t where id in (#[@loop(:ids, ':ids[i]', ',')])";
		SqlToyResult byNull = SqlConfigParseUtils.processSql(sql, names("ids"), new Object[] { null }, "mysql");
		SqlToyResult byEmpty = SqlConfigParseUtils.processSql(sql, names("ids"),
				new Object[] { Collections.emptyList() }, "mysql");
		assertEquals(normalize(byNull.getSql()), normalize(byEmpty.getSql()));
	}

	@Test
	public void whitespaceBlankKeepsHashLikeEmptyString() {
		String sql = "select * from t where 1=1 #[and a=:a] #[and b=:b]";
		SqlToyResult blank = SqlConfigParseUtils.processSql(sql, names("a", "b"), new Object[] { "", "2" }, "mysql");
		SqlToyResult ws = SqlConfigParseUtils.processSql(sql, names("a", "b"), new Object[] { "   ", "2" }, "mysql");
		assertEquals(normalize(blank.getSql()), normalize(ws.getSql()));
		assertEquals(2, blank.getParamsValue().length);
		assertEquals(2, ws.getParamsValue().length);
	}

	private static void assertCase(String name, String sql, String[] names, Object[] values, String[] mustContain,
			String[] mustNotContain, int paramLen) {
		SqlToyResult r = SqlConfigParseUtils.processSql(sql, names, values, "mysql");
		for (String expected : mustContain) {
			assertTrue(r.getSql().contains(expected), "[" + name + "] 应含 " + expected + " 实际:" + r.getSql());
		}
		for (String unexpected : mustNotContain) {
			assertFalse(r.getSql().contains(unexpected),
					"[" + name + "] 不应含 " + unexpected + " 实际:" + r.getSql());
		}
		assertEquals(paramLen, r.getParamsValue() == null ? 0 : r.getParamsValue().length, "[" + name + "] 参数个数");
	}

	private static String[] names(String... names) {
		return names;
	}

	private static String normalize(String sql) {
		return sql.replaceAll("\\s+", " ").trim().toLowerCase();
	}

	private static int countQ(String sql) {
		int n = 0;
		for (int i = 0; i < sql.length(); i++) {
			if (sql.charAt(i) == '?') {
				n++;
			}
		}
		return n;
	}
}
