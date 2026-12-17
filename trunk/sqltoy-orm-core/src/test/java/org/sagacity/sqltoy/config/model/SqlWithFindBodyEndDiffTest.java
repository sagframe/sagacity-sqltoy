package org.sagacity.sqltoy.config.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.utils.StringUtil;

/**
 * 通过 SqlWithAnalysis 的解析结果验证 CTE 边界、未闭合异常及 count 改写。
 */
public class SqlWithFindBodyEndDiffTest {

	private static void assertBodyBoundary(String fragment, int expectedEnd) {
		String sql = "with w as " + fragment + " select * from w";
		if (expectedEnd < 0) {
			assertThrows(IllegalArgumentException.class, () -> new SqlWithAnalysis(sql), sql);
			return;
		}
		SqlWithAnalysis parsed = new SqlWithAnalysis(sql);
		assertEquals(fragment.substring(1, expectedEnd), parsed.getWithSqlSet().get(0)[2], sql);
		assertEquals((fragment.substring(expectedEnd + 1) + " select * from w").trim(), parsed.getFootSql(), sql);
	}

	/** 穷举 CTE 左括号后长度 1 到 12 的括号串，检查旧实现可能静默截断的未闭合体。 */
	@Test
	public void exhaustiveBracketsDiff() {
		int maxLen = 12;
		int agree = 0;
		int divergeOnUnbalanced = 0;
		for (int len = 1; len <= maxLen; len++) {
			int total = 1 << len;
			for (int mask = 0; mask < total; mask++) {
				StringBuilder sb = new StringBuilder("(");
				for (int i = 0; i < len; i++) {
					sb.append((mask >> i & 1) == 1 ? ')' : '(');
				}
				String sql = sb.toString();
				int expected = StringUtil.getSymMarkIndexSkipQuoted("(", ")", sql, 0);
				assertBodyBoundary(sql, expected);
				int oldIdx = StringUtil.getSymMarkIndex("(", ")", sql, 0);
				if (expected != -1) {
					assertEquals(expected, oldIdx, "平衡括号场景旧实现应与新实现一致: " + sql);
					agree++;
				} else if (oldIdx != -1) {
					divergeOnUnbalanced++;
				}
			}
		}
		assertTrue(agree > 1000, "平衡场景样本应充分,实际:" + agree);
		assertTrue(divergeOnUnbalanced > 0, "应存在不平衡场景的新旧行为差异样本");
	}

	/** 穷举含单引号的短串，覆盖未闭合引号、双写转义和字面量内括号。 */
	@Test
	public void exhaustiveLiteralMixedDiff() {
		int maxLen = 6;
		char[] chars = { '(', ')', 'a', '\'' };
		int diffFromOld = 0;
		for (int len = 1; len <= maxLen; len++) {
			int total = 1 << (len * 2);
			for (int mask = 0; mask < total; mask++) {
				StringBuilder sb = new StringBuilder("(");
				for (int i = 0; i < len; i++) {
					sb.append(chars[(mask >> (i * 2)) & 3]);
				}
				String sql = sb.toString();
				int expected = StringUtil.getSymMarkIndexSkipQuoted("(", ")", sql, 0);
				assertBodyBoundary(sql, expected);
				int oldIdx = StringUtil.getSymMarkIndex("(", ")", sql, 0);
				if (oldIdx != expected) {
					diffFromOld++;
				}
			}
		}
		assertTrue(diffFromOld > 0, "字面量混合场景应存在新旧行为分歧样本:" + diffFromOld);
	}

	// ---------------- 专项语义case ----------------

	/**
	 * 替换目标的修复场景:体含收尾括号字符的字面量。旧实现把字面量内的括号
	 * 当终结导致截断,新实现返回真实配对位置
	 */
	@Test
	public void literalCloseParenFixed() {
		String body = "(select ')' as mark from t)";
		assertBodyBoundary(body, body.length() - 1);
		assertEquals(body.indexOf(')'), StringUtil.getSymMarkIndex("(", ")", body, 0));
	}

	/**
	 * ''成对转义字面量:字面量内的括号(含转义引号间的)不得参与配对
	 */
	@Test
	public void doubleQuoteEscapeLiteral() {
		String body = "(select 'it''s ) ( ok' as v, (select 1) as c from t)";
		assertBodyBoundary(body, body.length() - 1);
		String plain = "(select 'it''s ) ok' as v from t)";
		assertBodyBoundary(plain, plain.length() - 1);
	}

	/**
	 * 深层嵌套与字面量交错:深度计数必须正确归零
	 */
	@Test
	public void deepNestedWithLiterals() {
		String body = "((select concat('(', '(') from (select ')' as x) z) union (select 1))";
		assertBodyBoundary(body, body.length() - 1);
		assertBodyBoundary(body.substring(0, body.length() - 1), -1);
	}

	@Test
	public void bodyStartsAfterColumnListAndAs() {
		SqlWithAnalysis parsed = new SqlWithAnalysis("with cte(m) as (select ')' from t) select count(*) from cte");
		assertEquals("select ')' from t", parsed.getWithSqlSet().get(0)[2]);
		assertEquals("select count(*) from cte", parsed.getFootSql());
	}

	@Test
	public void backslashQuoteKnownLimitation() {
		// 'a\后跟引号:标准SQL下字面量为a\,其后的)参与配对
		String body = "(select 'a\\' as v)";
		assertBodyBoundary(body, body.length() - 1);
	}

	/**
	 * 已知局限(新旧一致):注释内的收尾括号不被跳过,会提前终结配对。
	 * 旧实现同样把注释内括号当终结,属维持现状而非回归
	 */
	@Test
	public void commentParenSameAsLegacy() {
		String body = "(select 1 /* ) */ from t)";
		assertBodyBoundary(body, body.indexOf(") */"));
	}

	// ---------------- SqlWithAnalysis端到端 ----------------

	/**
	 * 修复场景端到端:体含收尾括号字符的字面量时withSql/withSqlSet/rejectWithSql必须完整
	 */
	@Test
	public void parseWithLiteralParenBody() {
		SqlWithAnalysis w = new SqlWithAnalysis(
				"with w as (select ')' as mark from t where id=1) select * from w");
		assertTrue(w.isHasWith());
		assertEquals("with w as (select ')' as mark from t where id=1) ", w.getWithSql());
		String[] cte = w.getWithSqlSet().get(0);
		assertEquals("w", cte[0]);
		// 体内容=开括号之后至收尾括号之前(不含两端括号)
		assertEquals("select ')' as mark from t where id=1", cte[2], "体应完整提取至真实收尾括号");
		assertEquals("select * from w", w.getRejectWithSql().trim(), "主查询应完整剥离");
	}

	/**
	 * 多CTE且每个体都含字面量括号
	 */
	@Test
	public void parseMultipleCteWithLiteralParens() {
		SqlWithAnalysis w = new SqlWithAnalysis(
				"with a as (select '(' as l from t1), b as (select ')' as r from t2) select * from a, b");
		assertTrue(w.isHasWith());
		assertEquals(2, w.getWithSqlSet().size());
		assertEquals("a", w.getWithSqlSet().get(0)[0]);
		assertEquals("b", w.getWithSqlSet().get(1)[0]);
		assertEquals("select '(' as l from t1", w.getWithSqlSet().get(0)[2]);
		assertEquals("select ')' as r from t2", w.getWithSqlSet().get(1)[2]);
		assertEquals("with a as (select '(' as l from t1), b as (select ')' as r from t2) ", w.getWithSql());
		assertEquals("select * from a, b", w.getRejectWithSql().trim());
		assertTrue(w.getFootSql().startsWith("select"));
	}

	@Test
	public void unclosedBodyThrows() {
		String sql = "with a as (select id from t1 select * from t";
		IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> new SqlWithAnalysis(sql));
		assertTrue(error.getMessage().contains(sql));
	}

	@Test
	public void unbalancedSilentTruncationDiff() {
		String sql = "with a as (() select id from t";
		assertThrows(IllegalArgumentException.class, () -> new SqlWithAnalysis(sql));
		assertEquals(sql.indexOf(')'), StringUtil.getSymMarkIndex("(", ")", sql, 0));
	}

	@Test
	public void performanceSmoke() {
		// jre8同步适配:String.repeat(JDK11)改repeatText循环拼接
		String body = "select 'text ) ( literal' as v" + repeatText(", (select 'x)y(' from t", 8000)
				+ repeatText(")", 8000);
		String sql = "with w as (" + body + ") select * from w";
		long t1 = System.nanoTime();
		for (int i = 0; i < 50; i++) {
			assertEquals(body, new SqlWithAnalysis(sql).getWithSqlSet().get(0)[2]);
		}
		long newCost = System.nanoTime() - t1;
		assertTrue(newCost < 2_000_000_000L, "50轮大串扫描应在2秒内,实际:" + newCost / 1000000 + "ms");
	}

	// ---------------- count链路端到端 ----------------

	/**
	 * count端到端:with体含收尾括号字符的字面量时,getCountBySql的with剥离与
	 * count改写必须正确(H2实际执行);旧实现在此场景会把字面量内的)当with体
	 * 终结,导致with剥离破碎、count语句语法错误
	 */
	@Test
	public void countEndToEndWithLiteralParenBody() throws Exception {
		java.sql.Connection conn = java.sql.DriverManager.getConnection("jdbc:h2:mem:withbodyend;DB_CLOSE_DELAY=-1",
				"sa", "");
		try (java.sql.Statement st = conn.createStatement()) {
			st.execute("drop table if exists t");
			st.execute("create table t (id int, remark varchar(100))");
			st.execute("insert into t values (1,')marker(')");
			st.execute("insert into t values (2,'normal')");
		}
		org.sagacity.sqltoy.SqlToyContext context = new org.sagacity.sqltoy.SqlToyContext();
		org.sagacity.sqltoy.config.model.SqlToyConfig config = new org.sagacity.sqltoy.config.model.SqlToyConfig(null);
		config.setHasWith(true);
		String sql = "with w as (select ')' as mark from t where id=1) select * from w";
		Long count = org.sagacity.sqltoy.dialect.utils.DialectUtils.getCountBySql(context, config, sql, new Object[0],
				false, null, conn, org.sagacity.sqltoy.utils.DataSourceUtils.DBType.H2);
		assertEquals(1L, count.longValue(), "with体含括号字面量的count应正确执行并返回1");
		// 多CTE+字面量括号形态
		String sql2 = "with a as (select '(' as l from t where id=1), b as (select ')' as r from t where id=2) "
				+ "select a.l from a join b on a.l=b.r";
		config = new org.sagacity.sqltoy.config.model.SqlToyConfig(null);
		config.setHasWith(true);
		Long count2 = org.sagacity.sqltoy.dialect.utils.DialectUtils.getCountBySql(context, config, sql2,
				new Object[0], false, null, conn, org.sagacity.sqltoy.utils.DataSourceUtils.DBType.H2);
		assertEquals(0L, count2.longValue(), "多CTE字面量括号的count应正确执行(无交集返回0)");
		conn.close();
	}

	// jre8同步适配:String.repeat(JDK11)改循环拼接
	private static String charFill(char c, int count) {
		StringBuilder sb = new StringBuilder(Math.max(count, 0));
		for (int i = 0; i < count; i++) {
			sb.append(c);
		}
		return sb.toString();
	}

	private static String repeatText(String text, int count) {
		StringBuilder sb = new StringBuilder(text.length() * Math.max(count, 0));
		for (int i = 0; i < count; i++) {
			sb.append(text);
		}
		return sb.toString();
	}
}
