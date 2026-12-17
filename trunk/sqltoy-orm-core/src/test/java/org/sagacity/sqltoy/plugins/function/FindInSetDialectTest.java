package org.sagacity.sqltoy.plugins.function;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.config.SqlConfigParseUtils;
import org.sagacity.sqltoy.config.model.SqlToyResult;

/**
 * 回归锁定:find_in_set(str,逗号分隔串)的跨库改写——
 * MySQL语法系原生透传;其余库以"首尾补逗号+精确子串定位"的boolean形态表达完整元素相等。
 * 语义护栏:①产物必须boolean(pg系where不接受"非零整数即真",裸真值惯用法须直接可用);
 * ②禁用LIKE形态(元素含_/%%通配符会误命中,如NODE_11误命中NODE_1,节点清单恰以下划线
 * +数字命名);③函数后的">0/&gt;=1/!=0/&lt;&gt;0"与"=0"比较符由suffix钩子连带消费,
 * 显式比较惯用法与裸真值惯用法双兼容;"=1/=2/&gt;1/&lt;3"等位置比较按整数元素序号还原。
 */
public class FindInSetDialectTest {

	/** rainbow消费节点查询:find_in_set最典型的真实形态(裸真值+动态块拼接产物) */
	private final static String RAINBOW_SQL = "(mq_consumer_nodes is null or find_in_set(?,mq_consumer_nodes)) and status=1";

	@BeforeAll
	public static void init() {
		FunctionUtils.setFunctionConverts(Arrays.asList("default"));
	}

	@Test
	public void pgFamilyBareFormIsBoolean() {
		for (String dialect : new String[] { "postgresql", "postgresql14", "kingbase", "gaussdb", "opengauss",
				"oscar", "stardb", "mogdb", "vastbase" }) {
			String sql = FunctionUtils.getDialectSql(RAINBOW_SQL, dialect);
			String needle = "kingbase".equals(dialect) ? "select ? fis_arg" : "','||?||','";
			assertTrue(sql.contains("or (strpos(") && sql.contains(needle) && sql.endsWith(">0)) and status=1"),
					dialect + ": " + sql);
		}
	}

	@Test
	public void mysqlFamilyNativePassthrough() {
		// update 2026-11-12 OB移出mysql家族:框架约定dialect=oceanbase即Oracle模式租户,
		// 归Oracle系instr+||组合(见oracleFamilyUsesInstrConcatenation)
		for (String dialect : new String[] { "mysql", "mysql57", "tidb" }) {
			assertEquals(RAINBOW_SQL, FunctionUtils.getDialectSql(RAINBOW_SQL, dialect),
					dialect + "原生find_in_set应透传不改写");
		}
	}

	@Test
	public void mysqlSyntaxNoNativeUsesConcatInstr() {
		for (String dialect : new String[] { "doris", "starrocks" }) {
			String sql = FunctionUtils.getDialectSql(RAINBOW_SQL, dialect);
			assertTrue(sql.contains("instr(") && sql.contains("concat(',',mq_consumer_nodes,',')")
					&& sql.endsWith(", concat(',',?,','))>0)) and status=1"), dialect + ": " + sql);
		}
	}

	@Test
	public void oracleFamilyUsesInstrConcatenation() {
		for (String dialect : new String[] { "oracle", "oracle11", "dm", "oceanbase" }) {
			String sql = FunctionUtils.getDialectSql(RAINBOW_SQL, dialect);
			assertTrue(sql.contains("instr(") && sql.contains("','||mq_consumer_nodes||','")
					&& sql.contains("select ? fis_arg from dual") && sql.endsWith(">0)) and status=1"),
					dialect + ": " + sql);
		}
	}

	@Test
	public void sqlserverUsesCharindexPlus() {
		String sql = FunctionUtils.getDialectSql(RAINBOW_SQL, "sqlserver");
		assertTrue(sql.contains("charindex(','+cast((?) as nvarchar(max))+',', ")
				&& sql.contains("','+cast((mq_consumer_nodes) as nvarchar(max))+','"), sql);
	}

	@Test
	public void sqlServerNumericIdColumnUsesStringMembershipSemantics() throws Exception {
		String source = "select id from (select cast(1 as int) id, cast('1,vip' as varchar(30)) tags"
				+ " union all select 2,'2,user' union all select 12,'12,vip') t"
				+ " where find_in_set(id,:roles)>0 and find_in_set('vip',tags)>0 order by id";
		String converted = FunctionUtils.getDialectSql(source, "sqlserver");
		assertTrue(converted.contains("cast((id) as nvarchar(max))"), converted);
		SqlToyResult query = SqlConfigParseUtils.processSql(converted, new String[] { "roles" },
				new Object[] { "1,2" }, "sqlserver");
		Object[] params = query.getParamsValue();
		assertEquals(query.getSql().chars().filter(character -> character == '?').count(), params.length);
		assertTrue(Arrays.stream(params).allMatch("1,2"::equals));

		String url = "jdbc:sqlserver://localhost:1434;encrypt=false;trustServerCertificate=true";
		try (Connection ignored = DriverManager.getConnection(url, "sa", "Sqltoy@2026")) {
			// SQL Server 已启动时验证数值列与字符串列表的真实查询结果。
		} catch (Exception e) {
			assumeTrue(false, "SQL Server probe absent");
		}
		List<Integer> ids = new ArrayList<>();
		try (Connection conn = DriverManager.getConnection(url, "sa", "Sqltoy@2026");
				PreparedStatement statement = conn.prepareStatement(query.getSql())) {
			for (int i = 0; i < params.length; i++) {
				statement.setObject(i + 1, params[i]);
			}
			try (ResultSet rows = statement.executeQuery()) {
				while (rows.next()) {
					ids.add(rows.getInt(1));
				}
			}
		}
		assertEquals(Arrays.asList(1), ids);
	}

	@Test
	public void db2AndHanaLocateArgumentOrder() {
		String db2 = FunctionUtils.getDialectSql(RAINBOW_SQL, "db2");
		String hana = FunctionUtils.getDialectSql(RAINBOW_SQL, "hana");
		assertTrue(db2.contains("locate(','||?||',', "), "DB2针在前: " + db2);
		assertTrue(hana.contains("locate(") && hana.endsWith(", ','||?||',')>0)) and status=1"), "HANA草垛在前: " + hana);
	}

	@Test
	public void h2SqliteAndClickHouseForms() {
		for (String dialect : Arrays.asList("h2", "sqlite")) {
			String sql = FunctionUtils.getDialectSql(RAINBOW_SQL, dialect);
			assertTrue(sql.contains("instr(") && sql.contains("','||mq_consumer_nodes||','")
					&& sql.endsWith(", ','||?||',')>0)) and status=1"), dialect + ": " + sql);
		}
		String clickhouse = FunctionUtils.getDialectSql(RAINBOW_SQL, "clickhouse");
		assertTrue(clickhouse.contains("position(") && clickhouse.endsWith(", concat(',',?,','))>0)) and status=1"),
				clickhouse);
	}

	@Test
	public void comparisonSuffixConsumedAndRewritten() {
		String query = "select * from t where find_in_set('a',nodes)";
		String hit = FunctionUtils.getDialectSql(query + ">0", "postgresql");
		assertTrue(hit.contains("strpos(','||nodes||',', ','||'a'||',')") && hit.endsWith("end)>0)"), hit);
		for (String suffix : Arrays.asList(" >= 1", "!=0", " <> 0")) {
			assertEquals(hit, FunctionUtils.getDialectSql(query + suffix, "postgresql"), suffix);
		}
		assertEquals(hit.replace("end)>0)", "end)=0)"), FunctionUtils.getDialectSql(query + " = 0", "postgresql"));
		assertEquals(query + ">0", FunctionUtils.getDialectSql(query + ">0", "mysql"));
	}

	@Test
	public void dynamicConditionsKeepMembershipComparison() throws Exception {
		String named = "select id from t where find_in_set(id,:roles)>0";
		String plain = FunctionUtils.getDialectSql(named, "postgresql");
		for (String condition : Arrays.asList(" #[and id>=:minId]", " #[ OR id=:minId]")) {
			assertEquals(plain + condition, FunctionUtils.getDialectSql(named + condition, "postgresql"));
		}
		String rows = "select id from (values (1,'vip'),(2,'user,vip'),(3,'other')) t(id,tags) where ";
		try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:")) {
			String sql = rows + "find_in_set(?,tags)>0 #[and id>=?] order by id";
			assertEquals(Arrays.asList(2), queryIntegers(conn, assemble(sql, "h2", null, "vip", 2)));
			assertEquals(Arrays.asList(1, 2), queryIntegers(conn, assemble(sql, "h2", null, "vip", null)));
			// 动态算式仍属于比较右值，需要保留元素序号。
			assertEquals(Arrays.asList(2), queryIntegers(conn, assemble(rows + "find_in_set('vip',tags)>0 #[+ :delta]",
					"h2", new String[] { "delta" }, 1)));
		}
	}

	@Test
	public void positionComparisonSuffixSupported() {
		// update 2026-10-20 =1/=2等位置比较按整数位置表达式改写(原=1不消费/响亮失败)
		String equalsOne = FunctionUtils.getDialectSql("select * from t where find_in_set('a',nodes)=1",
				"postgresql");
		assertTrue(equalsOne.contains("case when strpos('a', ',') > 0 then 0 else case when (strpos(")
				&& equalsOne.endsWith(") = 1)"), "'=1'应改写为位置比较: " + equalsOne);
		String equalsTwo = FunctionUtils.getDialectSql("select * from t where find_in_set('a',nodes) = 2",
				"postgresql");
		assertTrue(equalsTwo.endsWith(") = 2)"), "'=2'应改写为位置比较: " + equalsTwo);
		String positional = "select * from t where find_in_set(?,nodes)=2";
		assertEquals(positional, FunctionUtils.getDialectSql(positional, "hana"));
	}

	@Test
	public void projectionReturnsIntegerPosition() {
		// 投影上下文必须返回整数元素序号,不能是boolean(SQLServer/HANA/DM的SELECT列表不接受boolean)
		String pg = FunctionUtils.getDialectSql("select find_in_set('a',nodes) from t", "postgresql");
		assertTrue(pg.contains("when strpos('a', ',') > 0 then 0 else case when ("),
				"投影应返回带逗号守卫的整数序号: " + pg);
		String sqlserver = FunctionUtils.getDialectSql("select find_in_set('a',nodes) from t", "sqlserver");
		assertTrue(sqlserver.contains("case when charindex(',', cast(('a') as nvarchar(max))) > 0 then 0 else case when ("),
				"SQLServer投影不得生成boolean比较: " + sqlserver);
		// MySQL原生即返回位置,保持透传
		assertEquals("select find_in_set('a',nodes) from t",
				FunctionUtils.getDialectSql("select find_in_set('a',nodes) from t", "mysql"));
	}

	@Test
	public void nullAndEmptyListsKeepMysqlPositionSemantics() throws Exception {
		String rows = " from (select 1 as id, cast(null as varchar(30)) as tags union all select 2, ''"
				+ " union all select 3, 'vip' union all select 4, 'basic,vip' union all select 5, 'vip,') t";
		String named = "find_in_set(:tag,tags)";
		String[] names = { "tag" };
		String order = " order by id";
		for (String dialect : Arrays.asList("sqlite", "h2")) {
			String url = "sqlite".equals(dialect) ? "jdbc:sqlite::memory:" : "jdbc:h2:mem:";
			try (Connection conn = DriverManager.getConnection(url)) {
				String projection = "select " + named + rows + order;
				assertEquals(Arrays.asList(null, 0, 1, 2, 1),
						queryIntegers(conn, assemble(projection, dialect, names, "vip")), dialect);
				assertEquals(Arrays.asList(null, 0, 0, 0, 2),
						queryIntegers(conn, assemble(projection, dialect, names, "")), dialect);
				assertEquals(Arrays.asList(null, null, null, null, null),
						queryIntegers(conn, assemble(projection, dialect, names, (Object) null)), dialect);
				String filter = "select id" + rows + " where " + named;
				assertEquals(Arrays.asList(3, 5), queryIntegers(conn, assemble(filter + "=1" + order, dialect, names, "vip")),
						dialect);
				assertEquals(Arrays.asList(2), queryIntegers(conn, assemble(filter + "=0" + order, dialect, names, "vip")),
						dialect);
				assertEquals(Arrays.asList(5), queryIntegers(conn, assemble(filter + ">0" + order, dialect, names, "")),
						dialect);
				assertEquals(Arrays.asList(2), queryIntegers(conn, assemble("select id" + rows + " where not (" + named + ">0)"
						+ order, dialect, names, "vip")), dialect);
				String positionalFilter = "select id" + rows + " where find_in_set(?,tags)";
				assertEquals(Arrays.asList(5), queryIntegers(conn, assemble(positionalFilter + ">0" + order, dialect, null, "")),
						dialect);
				assertEquals(Arrays.asList(2), queryIntegers(conn, assemble(positionalFilter + "=0" + order, dialect, null, "vip")),
						dialect);
				assertEquals(Arrays.asList(), queryIntegers(conn, assemble(positionalFilter + "=0" + order, dialect, null,
						(Object) null)), dialect);
				SqlToyResult positional = assemble("select id" + rows + " where id>=? and find_in_set(?,tags)>0"
						+ " and id<=?" + order, dialect, null, 3, "vip", 4);
				assertArrayEquals(new Object[] { 3, "vip", 4 }, positional.getParamsValue(), dialect);
				assertEquals(Arrays.asList(3, 4), queryIntegers(conn, positional), dialect);
			}
		}
	}

	@Test
	public void listPositionAndNumericComparisonsKeepIntegerSemantics() throws Exception {
		String rows = " from (select 1 as id,'vip' as tags union all select 2,'basic,vip'"
				+ " union all select 3,'basic,other,vip' union all select 4,'' union all select 5,null) t";
		String where = "select id" + rows + " where find_in_set(:tag,tags)";
		String order = " order by id";
		for (String dialect : Arrays.asList("h2", "sqlite")) {
			String url = "h2".equals(dialect) ? "jdbc:h2:mem:" : "jdbc:sqlite::memory:";
			try (Connection conn = DriverManager.getConnection(url)) {
				assertEquals(Arrays.asList(2, 3), queryIntegers(conn, assemble(where + " between 2 and 3" + order,
						dialect, new String[] { "tag" }, "vip")));
				assertEquals(Arrays.asList(2, 3), queryIntegers(conn, assemble(where + " in (2,3)" + order,
						dialect, new String[] { "tag" }, "vip")));
				assertEquals(Arrays.asList(1, 2, 3), queryIntegers(conn, assemble(where + ">0.5" + order,
						dialect, new String[] { "tag" }, "vip")));
				assertEquals(Arrays.asList(2, 3), queryIntegers(conn, assemble(where + ">:minimum" + order,
						dialect, new String[] { "tag", "minimum" }, "vip", new java.math.BigDecimal("1.5"))));
				assertEquals(Arrays.asList(2), queryIntegers(conn, assemble("select id" + rows
						+ " where coalesce(find_in_set(:tag,tags),0)=2" + order,
						dialect, new String[] { "tag" }, "vip")));
			}
		}
	}

	@Test
	public void unsupportedPositionalArgumentsAreKept() {
		for (String sql : Arrays.asList("select find_in_set(?,?)", "select find_in_set(tag,?) from t",
				"select find_in_set('a,b',?) from t",
				"select id from t where find_in_set(?,tags)=2", "select id from t where find_in_set(tag,?)=2",
				"select id from t where find_in_set(?,?)>0", "select id from t where find_in_set(tag,coalesce(?,''))>0",
				"select id from t where find_in_set (tag,?)>0")) {
			for (String dialect : Arrays.asList("postgresql", "sqlserver", "h2", "sqlite", "oracle", "kingbase", "db2")) {
				assertEquals(sql, FunctionUtils.getDialectSql(sql, dialect), dialect);
			}
		}
		String aggregate = "select sum(case when find_in_set(tag,?)>0 then 1 else 0 end) from t";
		assertEquals(aggregate, FunctionUtils.getDialectSql(aggregate, "sqlserver"));
	}

	@Test
	public void positionalListConditionsUseOnePlaceholder() {
		for (String sql : Arrays.asList("select id from t where find_in_set(tag,?)",
				"select id from t where find_in_set(tag,?)>0", "select id from t where find_in_set('',?)=0")) {
			for (String dialect : Arrays.asList("postgresql", "postgresql14", "kingbase", "gaussdb", "opengauss", "oscar",
					"stardb", "mogdb", "vastbase", "highgo", "sqlserver", "h2", "oracle", "oracle11", "oceanbase",
					"db2")) {
				String converted = FunctionUtils.getDialectSql(sql, dialect);
				assertFalse(converted.contains("find_in_set("), dialect + ": " + converted);
				assertEquals(1, converted.chars().filter(character -> character == '?').count(),
						dialect + ": " + converted);
			}
			assertEquals(sql, FunctionUtils.getDialectSql(sql, "sqlite"));
			assertEquals(sql, FunctionUtils.getDialectSql(sql, "mysql"));
		}
		for (String dialect : Arrays.asList("oracle", "oracle11", "oceanbase")) {
			String converted = FunctionUtils.getDialectSql("select id from t where find_in_set('x',?)>0", dialect);
			assertTrue(converted.contains("select ? fis_list from dual"), dialect + ": " + converted);
			assertEquals(1, converted.chars().filter(character -> character == '?').count(), dialect + ": " + converted);
		}
	}

	@Test
	public void positionalListConditionsKeepOrderAndNullSemantics() throws Exception {
		String query = "select id from (values (1,'vip'),(2,'user'),(3,''),(4,cast(null as varchar)),(5,'admin'))"
				+ " sqltoy_args(id,fis_list) where ";
		String predicate = "find_in_set(fis_list,?)";
		String order = " order by id";
		String dialect = "h2";
		try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:")) {
			SqlToyResult bound = assemble(query + "id>=? and " + predicate + ">0 and id<=?" + order,
					dialect, null, 2, "vip,user,admin", 3);
			assertArrayEquals(new Object[] { 2, "vip,user,admin", 3 }, bound.getParamsValue());
			assertEquals(Arrays.asList(2), queryIntegers(conn, bound));
			assertEquals(Arrays.asList(1, 3), queryIntegers(conn, assemble(query + predicate + order, dialect, null, "vip,")));
			assertEquals(Arrays.asList(2, 3, 5),
					queryIntegers(conn, assemble(query + predicate + "=0" + order, dialect, null, "vip")));
			assertEquals(Arrays.asList(), queryIntegers(conn, assemble(query + predicate + ">0" + order, dialect, null, "")));
			assertEquals(Arrays.asList(1, 2, 3, 5),
					queryIntegers(conn, assemble(query + predicate + "=0" + order, dialect, null, "")));
			assertEquals(Arrays.asList(),
					queryIntegers(conn, assemble(query + predicate + "=0" + order, dialect, null, (Object) null)));
			assertEquals(Arrays.asList(1), queryIntegers(conn, assemble(query + "find_in_set(fis_list,:roles)>0" + order,
					dialect, new String[] { "roles" }, "vip")));
		}
	}

	private static SqlToyResult assemble(String sql, String dialect, String[] names, Object... values) {
		return SqlConfigParseUtils.processSql(FunctionUtils.getDialectSql(sql, dialect), names, values, dialect);
	}

	private static List<Integer> queryIntegers(Connection conn, SqlToyResult query) throws Exception {
		List<Integer> results = new ArrayList<>();
		try (PreparedStatement statement = conn.prepareStatement(query.getSql())) {
			Object[] values = query.getParamsValue();
			for (int i = 0; i < values.length; i++) {
				statement.setObject(i + 1, values[i]);
			}
			try (ResultSet rows = statement.executeQuery()) {
				while (rows.next()) {
					int value = rows.getInt(1);
					results.add(rows.wasNull() ? null : value);
				}
			}
		}
		return results;
	}

	@Test
	public void uppercaseAndNestedInsideOtherFunction() {
		// 大写形态同样命中(正则不区分大小写)
		String upper = FunctionUtils.getDialectSql("select * from t where FIND_IN_SET('a',tags)", "postgresql");
		assertTrue(upper.contains("strpos("), "大写FIND_IN_SET应被转换");
		assertFalse(upper.toLowerCase().contains("find_in_set"), "转换后不应残留find_in_set");
		// 嵌套在其他函数参数内(case when的boolean上下文)逐层展开
		String nested = FunctionUtils.getDialectSql(
				"select case when find_in_set('a',tags)>0 then 1 else 0 end from t", "postgresql");
		assertTrue(nested.contains("strpos(','||tags||',', ','||'a'||',')")
				&& nested.endsWith("end)>0) then 1 else 0 end from t"),
				"case when内嵌find_in_set>0应两层各自完成转换");
	}

	@Test
	public void malformedArgsKeptForLoudFailure() {
		// 单参形态语义不明,原样保留交由目标库响亮报错
		String malformed = "select find_in_set(only_one_arg) from t";
		assertEquals(malformed, FunctionUtils.getDialectSql(malformed, "postgresql"), "参数不完整应原样保留");
	}

	@Test
	public void literalContentNotConverted() {
		// 字面量内的函数文本不受转换破坏
		String sql = "select 'find_in_set(a,b)' from t";
		assertEquals(sql, FunctionUtils.getDialectSql(sql, "postgresql"), "字面量内的find_in_set文本不应被改写");
	}

	@Test
	public void literalWithCommaIsNotAnElement() {
		// update 2026-10-20 mysql实测find_in_set('a,b','a,b')=0(首参含逗号不是完整元素),
		// 改写形态不得把',a,b,'整段误判为命中
		assertEquals("select * from t where ((case when ('a,b') is null then null else 0 end)>0)",
				FunctionUtils.getDialectSql("select * from t where find_in_set('a,b','a,b')", "postgresql"));
		assertEquals("select * from t where ((case when ('a,b') is null then null else 0 end)=0)",
				FunctionUtils.getDialectSql("select * from t where find_in_set('a,b','a,b') = 0", "postgresql"));
		// MySQL原生语义正确,原样透传
		assertEquals("select * from t where find_in_set('a,b','a,b')",
				FunctionUtils.getDialectSql("select * from t where find_in_set('a,b','a,b')", "mysql"));
	}
}
