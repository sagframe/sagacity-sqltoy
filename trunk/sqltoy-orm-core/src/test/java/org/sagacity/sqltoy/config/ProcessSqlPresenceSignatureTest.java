package org.sagacity.sqltoy.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.config.model.SqlToyResult;

/**
 * processSql 结构缓存用的 presence 语义金标准(优化前无缓存亦须成立)。
 * <p>
 * 约定(与 {@code processMarkContent} / {@code @blank} 行为对齐):
 * <ul>
 * <li>{@code NULL} 与空集合/空数组均剔除 {@code #[]} 片段</li>
 * <li>空白字符串 {@code ""} 不按 null 剔除 {@code #[]}(行为异于 NULL;结构签名塌缩后与 PRESENT 同为 1)</li>
 * <li>细粒度 {@code Kind} 四类;结构签名塌缩为 MISSING=0 / PRESENT=1,{@code @loop} 另附 {@code #size}</li>
 * <li>同 presence、不同具体值 → 结构 SQL(子句去留 / {@code ?} 个数)相同</li>
 * <li>{@code @loop} 集合 size 不同 → 结构不同;null 与空集合签名同为 {@code 0#0}</li>
 * <li>dialect 参与键隔离,不改变 {@code #[]} 裁剪结构本身</li>
 * </ul>
 */
public class ProcessSqlPresenceSignatureTest {

	private static final String DYN_SQL = "select * from t_order t where 1=1 #[and t.status=:status] #[and t.org=:org]";

	@Test
	public void nullAndEmptyCollectionBothStripHashBlock() {
		SqlToyResult byNull = process(DYN_SQL, names("status", "org"), new Object[] { null, "O1" });
		SqlToyResult byEmptyList = process(DYN_SQL, names("status", "org"),
				new Object[] { Collections.emptyList(), "O1" });
		SqlToyResult byEmptyArray = process(DYN_SQL, names("status", "org"), new Object[] { new Object[0], "O1" });

		assertFalse(byNull.getSql().contains("t.status"), byNull.getSql());
		assertTrue(byNull.getSql().contains("t.org"), byNull.getSql());
		assertEquals(normalize(byNull.getSql()), normalize(byEmptyList.getSql()));
		assertEquals(normalize(byNull.getSql()), normalize(byEmptyArray.getSql()));
		assertEquals(1, byNull.getParamsValue().length);
		assertEquals(1, byEmptyList.getParamsValue().length);
		assertEquals(1, byEmptyArray.getParamsValue().length);
	}

	@Test
	public void blankStringKeepsHashBlockUnlikeNull() {
		SqlToyResult byNull = process(DYN_SQL, names("status", "org"), new Object[] { null, "O1" });
		SqlToyResult byBlank = process(DYN_SQL, names("status", "org"), new Object[] { "", "O1" });

		assertFalse(byNull.getSql().contains("t.status"), byNull.getSql());
		assertTrue(byBlank.getSql().contains("t.status"), byBlank.getSql());
		assertNotEquals(normalize(byNull.getSql()), normalize(byBlank.getSql()));
		assertEquals(1, byNull.getParamsValue().length);
		assertEquals(2, byBlank.getParamsValue().length);
	}

	@Test
	public void samePresenceDifferentValuesShareStructure() {
		SqlToyResult a = process(DYN_SQL, names("status", "org"), new Object[] { "A", "O1" });
		SqlToyResult b = process(DYN_SQL, names("status", "org"), new Object[] { "B", "O2" });

		assertEquals(normalize(a.getSql()), normalize(b.getSql()));
		assertEquals(a.getParamsValue().length, b.getParamsValue().length);
		assertEquals("A", a.getParamsValue()[0]);
		assertEquals("B", b.getParamsValue()[0]);
	}

	@Test
	public void differentPresenceYieldsDifferentStructure() {
		SqlToyResult both = process(DYN_SQL, names("status", "org"), new Object[] { "1", "O1" });
		SqlToyResult onlyOrg = process(DYN_SQL, names("status", "org"), new Object[] { null, "O1" });
		SqlToyResult none = process(DYN_SQL, names("status", "org"), new Object[] { null, null });

		assertNotEquals(normalize(both.getSql()), normalize(onlyOrg.getSql()));
		assertNotEquals(normalize(onlyOrg.getSql()), normalize(none.getSql()));
		assertEquals(2, both.getParamsValue().length);
		assertEquals(1, onlyOrg.getParamsValue().length);
		assertEquals(0, none.getParamsValue().length);
	}

	@Test
	public void blankInsideHashWithAtBlankConsumesBlankSlot() {
		String sql = "select * from view_lowcode_postion where 1=1 #[@blank(:roleId) and role_id=:roleId]";
		SqlToyResult present = process(sql, names("roleId"), new Object[] { "R1" });
		SqlToyResult blank = process(sql, names("roleId"), new Object[] { "" });
		SqlToyResult absent = process(sql, names("roleId"), new Object[] { null });

		assertTrue(present.getSql().contains("role_id"), present.getSql());
		assertTrue(blank.getSql().contains("role_id"), blank.getSql());
		assertFalse(absent.getSql().contains("role_id"), absent.getSql());
		// @blank 占位参数被剥离,剩余 role_id=?
		assertEquals(1, present.getParamsValue().length);
		assertEquals(1, blank.getParamsValue().length);
		assertEquals(0, absent.getParamsValue().length);
	}

	@Test
	public void loopSizeChangesStructure() {
		String sql = "select * from t where id in (#[@loop(:ids, ':ids[i]', ',')])";
		SqlToyResult size2 = process(sql, names("ids"), new Object[] { Arrays.asList(1, 2) });
		SqlToyResult size3 = process(sql, names("ids"), new Object[] { Arrays.asList(1, 2, 3) });

		// @loop 拼接模式把元素内联进 SQL(未必保留 ?),以归一化 SQL 与长度区分 size
		assertNotEquals(normalize(size2.getSql()), normalize(size3.getSql()));
		assertTrue(size2.getSql().length() < size3.getSql().length(), size2.getSql() + " | " + size3.getSql());
	}

	@Test
	public void loopNullAndEmptyShareSignature() {
		String[] names = names("ids");
		java.util.Set<String> loop = Collections.singleton("ids");
		String sigNull = ProcessSqlPresence.signature(names, new Object[] { null }, loop);
		String sigEmpty = ProcessSqlPresence.signature(names, new Object[] { Collections.emptyList() }, loop);
		assertEquals(sigNull, sigEmpty);
		assertTrue(sigNull.contains("=0#0"), sigNull);
	}

	@Test
	public void signatureHandlesShortValuesAndNullNames() {
		assertEquals("|-", ProcessSqlPresence.signature(null, null, null));
		String[] names = names("a", "b");
		String shortVals = ProcessSqlPresence.signature(names, new Object[] { "A" }, null);
		String explicitNull = ProcessSqlPresence.signature(names, new Object[] { "A", null }, null);
		assertEquals(explicitNull, shortVals);
	}

	@Test
	public void dialectDoesNotChangeHashTrimStructure() {
		SqlToyResult mysql = process(DYN_SQL, names("status", "org"), new Object[] { null, "O1" }, "mysql");
		SqlToyResult oracle = process(DYN_SQL, names("status", "org"), new Object[] { null, "O1" }, "oracle");
		assertEquals(normalize(mysql.getSql()), normalize(oracle.getSql()));
		assertEquals(mysql.getParamsValue().length, oracle.getParamsValue().length);
	}

	@Test
	public void presenceClassifierMatchesNullEmptyBlankPresent() {
		assertEquals(ProcessSqlPresence.Kind.NULL, ProcessSqlPresence.classify(null));
		assertEquals(ProcessSqlPresence.Kind.EMPTY, ProcessSqlPresence.classify(Collections.emptyList()));
		assertEquals(ProcessSqlPresence.Kind.EMPTY, ProcessSqlPresence.classify(new Object[0]));
		assertEquals(ProcessSqlPresence.Kind.BLANK, ProcessSqlPresence.classify(""));
		assertEquals(ProcessSqlPresence.Kind.BLANK, ProcessSqlPresence.classify("   "));
		assertEquals(ProcessSqlPresence.Kind.PRESENT, ProcessSqlPresence.classify("A"));
		assertEquals(ProcessSqlPresence.Kind.PRESENT, ProcessSqlPresence.classify(Arrays.asList("A")));
	}

	@Test
	public void signatureEqualWhenPresenceEqualIgnoringConcreteValues() {
		String[] names = names("status", "org");
		String sigA = ProcessSqlPresence.signature(names, new Object[] { "A", null }, null);
		String sigB = ProcessSqlPresence.signature(names, new Object[] { "B", null }, null);
		String sigBlank = ProcessSqlPresence.signature(names, new Object[] { "", null }, null);
		String sigEmpty = ProcessSqlPresence.signature(names, new Object[] { Collections.emptyList(), null }, null);
		String sigC = ProcessSqlPresence.signature(names, new Object[] { null, "O" }, null);
		assertEquals(sigA, sigB);
		// 结构段:空白串与非空同属 PRESENT;null 与空集合同属 MISSING
		assertEquals(sigA, sigBlank);
		assertEquals(ProcessSqlPresence.signature(names, new Object[] { null, null }, null), sigEmpty);
		assertNotEquals(sigA, sigC);
	}

	@Test
	public void signatureIncludesLoopSize() {
		String[] names = names("ids");
		String s2 = ProcessSqlPresence.signature(names, new Object[] { Arrays.asList(1, 2) },
				Collections.singleton("ids"));
		String s3 = ProcessSqlPresence.signature(names, new Object[] { Arrays.asList(1, 2, 3) },
				Collections.singleton("ids"));
		assertNotEquals(s2, s3);
	}

	@Test
	public void signatureIncludesDialect() {
		String[] names = names("status");
		String mysql = ProcessSqlPresence.signature(names, new Object[] { "1" }, null, "mysql");
		String oracle = ProcessSqlPresence.signature(names, new Object[] { "1" }, null, "oracle");
		assertNotEquals(mysql, oracle);
	}

	private static SqlToyResult process(String sql, String[] names, Object[] values) {
		return process(sql, names, values, "mysql");
	}

	private static SqlToyResult process(String sql, String[] names, Object[] values, String dialect) {
		return SqlConfigParseUtils.processSql(sql, names, values, dialect);
	}

	private static String[] names(String... names) {
		return names;
	}

	private static String normalize(String sql) {
		return sql.replaceAll("\\s+", " ").trim().toLowerCase();
	}

	private static int countArgs(String sql) {
		int n = 0;
		for (int i = 0; i < sql.length(); i++) {
			if (sql.charAt(i) == '?') {
				n++;
			}
		}
		return n;
	}
}
