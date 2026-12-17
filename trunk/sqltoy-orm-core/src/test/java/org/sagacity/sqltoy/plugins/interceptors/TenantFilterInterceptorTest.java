package org.sagacity.sqltoy.plugins.interceptors;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.config.model.EntityMeta;
import org.sagacity.sqltoy.plugins.IUnifyFieldsHandler;
import org.sagacity.sqltoy.config.model.OperateType;
import org.sagacity.sqltoy.config.model.SqlToyConfig;
import org.sagacity.sqltoy.config.model.SqlToyResult;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;

/**
 * 回归测试：租户拦截器对租户值做'→''转义(单租户与多租户in分支),
 * 含引号的租户id被禁锢在字面量内,不能改写SQL破坏租户隔离
 */
public class TenantFilterInterceptorTest {

	// 最小化SqlToyContext子类:提供UnifyFieldsHandler与含租户字段的EntityMeta
	static class TestContext extends SqlToyContext {
		private final String[] tenants;

		TestContext(String... tenants) {
			this.tenants = tenants;
		}

		@Override
		public org.sagacity.sqltoy.plugins.IUnifyFieldsHandler getUnifyFieldsHandler() {
			return new org.sagacity.sqltoy.plugins.IUnifyFieldsHandler() {
				@Override
				public String[] authTenants(Class entityClass, OperateType operateType) {
					return tenants;
				}

				@Override
				public String getUserTenantId() {
					return (tenants != null && tenants.length > 0) ? tenants[0] : null;
				}
			};
		}

		@Override
		public EntityMeta getEntityMeta(Class<?> entityClass) {
			EntityMeta meta = new EntityMeta();
			meta.setTableName("staff_info");
			// 模拟@Tenant(field="tenantId") + @Column(name="TENANT_ID")
			meta.setTenantField("tenantId");
			meta.addFieldMeta(new org.sagacity.sqltoy.config.model.FieldMeta("tenantId", "TENANT_ID", null, null,
					java.sql.Types.VARCHAR, true, false, 20, 0, 0));
			return meta;
		}
	}

	private static String decorate(SqlToyContext context, String sql) {
		TenantFilterInterceptor interceptor = new TenantFilterInterceptor();
		SqlToyResult result = interceptor.decorate(context, new SqlToyConfig("mysql"), OperateType.singleTable,
				new SqlToyResult(sql, new Object[0]), StaffBean.class, DBType.MYSQL);
		return result.getSql();
	}

	public static class StaffBean {
	}

	@Test
	public void topLevelOrIsGroupedBeforeSqlTail() {
		String condition = "status=1 or status=2";
		String[] tails = { "", " order by id", " group by id having count(*)>0", " limit ? offset ?",
				" offset ? rows fetch next ? rows only", " fetch first 10 rows only", " for update",
				" lock in share mode", " option (recompile)", " returning id", ";" };
		for (String tail : tails) {
			String sql = decorate(new TestContext("T1"), "select id from staff_info where " + condition + tail);
			assertTrue(sql.contains("TENANT_ID='T1' and ( " + condition), sql);
			assertTrue(sql.endsWith("\n) " + tail.trim()) || sql.endsWith("\n) " + tail), sql);
		}
	}

	@Test
	public void nestedOrQuotedTextAndCommentsKeepConditionBoundaries() {
		String nested = "exists (select 1 from other_staff where a=1 or b=2 order by id)";
		String sql = decorate(new TestContext("T1"), "select id from staff_info where " + nested
				+ " and name='or order by' /* or limit 1 */");
		assertFalse(sql.contains("and ("), sql);
		assertTrue(sql.contains(nested), sql);
		String outerOr = decorate(new TestContext("T1"), "select id from staff_info where " + nested
				+ " or status=2 -- trailing comment\n order by id");
		assertTrue(outerOr.contains("and ( " + nested + " or status=2 -- trailing comment"), outerOr);
		assertTrue(outerOr.endsWith("\n) order by id"), outerOr);
		String quoted = decorate(new TestContext("T1"),
				"select id from staff_info where `or`=1 and [order by]=2 and \"returning\"=3");
		assertFalse(quoted.contains("and ("), quoted);
		String optionColumn = decorate(new TestContext("T1"),
				"select id from staff_info where option=1 or status=2");
		assertTrue(optionColumn.contains("and ( option=1 or status=2"), optionColumn);
	}

	@Test
	public void andOnlyAndAlreadyGroupedConditionsRetainExistingSqlShape() {
		assertEquals("select id from staff_info  where TENANT_ID='T1' and  status=1 and id>0",
				decorate(new TestContext("T1"), "select id from staff_info where status=1 and id>0"));
		String grouped = decorate(new TestContext("T1"),
				"select id from staff_info where (status=1 or status=2) and id>0");
		assertTrue(grouped.endsWith("and  (status=1 or status=2) and id>0"), grouped);
	}

	@Test
	public void subqueryWhereBeforeMainWhereKeepsTenantOnMainTable() {
		// select列表中的标量子查询自带where,不能把租户条件拼进子查询而漏掉主表
		String sql = decorate(new TestContext("T1"),
				"select (select count(*) from staff_info s2 where s2.pid=staff_info.id) cnt "
						+ "from staff_info where status=1 or status=2");
		assertFalse(sql.contains("s2 where TENANT_ID"), sql);
		assertTrue(sql.contains("from staff_info  where TENANT_ID='T1' and ( status=1 or status=2"), sql);
	}

	@Test
	public void subqueryGroupByWithoutMainWhereAppendsTenantAtTopLevel() {
		// 主查询无where时,子查询内的group by不能被当作主查询尾缀
		String sql = decorate(new TestContext("T1"),
				"select (select count(*) from staff_info s2 group by s2.pid) cnt from staff_info");
		assertFalse(sql.contains("s2 where TENANT_ID"), sql);
		assertTrue(sql.trim().endsWith("from staff_info where TENANT_ID='T1'"), sql);
	}

	@Test
	public void subqueryTenantConditionDoesNotDisableMainTenantFilter() {
		// 子查询内的tenant_id=不能作为"已过滤"依据,否则主表失去租户条件
		String sql = decorate(new TestContext("T1"),
				"select id from staff_info where a=1 and exists (select 1 from x where x.tenant_id='T2')");
		assertTrue(sql.contains("from staff_info  where TENANT_ID='T1' and  a=1"), sql);
	}

	@Test
	public void emptyStringLiteralKeepsOrGrouping() {
		// 空串''不能被当成成对转义而复用到后面的引号,否则顶层OR检测失效
		String sql = decorate(new TestContext("T1"),
				"select id from staff_info where name='' or status=2");
		assertTrue(sql.contains("where TENANT_ID='T1' and ( name='' or status=2"), sql);
	}

	@Test
	public void singleTenantWithQuoteEscaped() {
		String sql = decorate(new TestContext("T001' or '1'='1"), "select * from staff_info");
		// 修复前:tenant_id='T001' or '1'='1' → or条件逃出字面量,租户隔离被破坏
		assertTrue(sql.contains("'T001'' or ''1''=''1'"), "实际:" + sql);
		assertFalse(sql.contains("'T001' or"), "未转义的引号不应出现,实际:" + sql);
	}

	@Test
	public void multiTenantInWithQuoteEscaped() {
		String sql = decorate(new TestContext("A1", "B'2"), "select * from staff_info");
		// in分支每个值独立转义
		assertTrue(sql.contains("'A1'") && sql.contains("'B''2'"), "实际:" + sql);
		assertFalse(sql.contains("'B'2"), "实际:" + sql);
	}

	@Test
	public void normalTenantUnchanged() {
		String sql = decorate(new TestContext("T001"), "select * from staff_info");
		assertTrue(sql.contains("TENANT_ID='T001'"), "实际:" + sql);
	}

	@Test
	public void tenantConditionInsertedBeforePageTail() {
		// update 2026-11-12 无where的实体分页SQL已带分页尾缀,租户条件必须插在其前:
		// 原实现concat到末尾,条件落在limit之后,串行/并行分页均报语法错(H2真库复现)
		String mysql = decorate(new TestContext("T1"), "select id,vc_col from staff_info  limit ? offset ?  ");
		assertTrue(mysql.contains("where TENANT_ID='T1' limit"), "租户条件应在limit前,实际:" + mysql);
		// sqlserver:order by + offset rows fetch next,取最早位置(order by)插入
		String ss = decorate(new TestContext("T1"),
				"select id from staff_info order by id offset ? rows fetch next ? rows only ");
		assertTrue(ss.indexOf("where TENANT_ID") > 0 && ss.indexOf("where TENANT_ID") < ss.indexOf("order by"),
				"租户条件应在order by前,实际:" + ss);
		// db2/oracle:fetch first尾缀
		String db2 = decorate(new TestContext("T1"), "select id from staff_info fetch first 10 rows only ");
		assertTrue(db2.contains("where TENANT_ID='T1' fetch"), "租户条件应在fetch前,实际:" + db2);
		// fetch_size类列名不误判为分页尾缀,仍追加末尾
		String col = decorate(new TestContext("T1"), "select fetch_size from staff_info");
		assertTrue(col.contains("from staff_info where TENANT_ID='T1'"), "列名fetch_size不应触发尾缀定位,实际:" + col);
		// 字面量内的limit不干扰定位(掩码口径):已有where走替换分支,租户条件在字面量条件之前
		String literal = decorate(new TestContext("T1"), "select id from staff_info where name='limit 5'");
		assertTrue(literal.contains("TENANT_ID='T1'") && literal.contains("name='limit 5'")
				&& literal.indexOf("TENANT_ID") < literal.indexOf("name="), "已有where走替换分支,实际:" + literal);
	}

	@Test
	public void pageTailAtEndOfSqlWithoutTrailingBlank() {
		// update 2026-11-12 评审R1:SQL以limit尾缀结束(无尾随空白)同样须命中——
		// findTop实体查询的MySQL/DB2/Oracle top SQL正是"... limit <topSize>"形态;
		// 多位数字limit也须命中(单位数字匹配会在"limit 10"的1后停下)
		String q = decorate(new TestContext("T1"), "select id from staff_info limit ?");
		assertTrue(q.contains("where TENANT_ID='T1' limit"), "limit ?结尾:" + q);
		String n = decorate(new TestContext("T1"), "select id from staff_info limit 10");
		assertTrue(n.contains("where TENANT_ID='T1' limit"), "limit 10结尾:" + n);
		String no = decorate(new TestContext("T1"), "select id from staff_info limit 10 offset 20");
		assertTrue(no.contains("where TENANT_ID='T1' limit"), "limit 10 offset 20结尾:" + no);
		String comma = decorate(new TestContext("T1"), "select id from staff_info limit ?,?");
		assertTrue(comma.contains("where TENANT_ID='T1' limit"), "limit ?,?形态:" + comma);
	}

	@Test
	public void unionWithTenantFilterIsRejected() {
		for (String operator : new String[] { "union all", "minus", "intersect", "except" }) {
			IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
					() -> decorate(new TestContext("T1"),
							"select id from staff_info where a=1 " + operator
									+ " select id from staff_info where b=2"));
			assertTrue(error.getMessage().contains(operator.split(" ")[0].toUpperCase()), error.getMessage());
		}
	}
}
