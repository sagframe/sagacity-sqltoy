package org.sagacity.sqltoy.dialect;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.dialect.impl.MySqlDialect;
import org.sagacity.sqltoy.model.inner.QueryExecutorExtend;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;
import org.sagacity.sqltoy.utils.DateUtil;
import org.sagacity.sqltoy.model.DBProfile;

/**
 * @project sagacity-sqltoy
 * @description 本处测试类仅仅是开发过程中验证不同数据库方言针对sqltoy后台对象操作具体语法实现,实际sqltoy
 *              相关增删改操作全部基于对象完成， 请勿以为实际使用sqltoy需要如此复杂的写sql
 *              <p>
 *              update 2026-12-06 用例改为按 schema 门禁:原实现零断言且 catch 后仅 printStackTrace,
 *              遗留演示库表不存在时照样计入通过却什么都没验。现所需表缺失即按跳过上报,
 *              表存在时方言调用抛异常即为失败(门禁必须在 catch 之外,否则 TestAbortedException 会被吞掉)
 * @author zhongxuchen
 * @version id:MySqlDialectTest.java,Revision:v1.0,Date:2015-02-13
 */
public class MySqlDialectTest {

	@Test
	public void testInsertDefaultValue() throws Exception {
		try (Connection conn = DBUtilsTest.probeConnection("mysql", DBUtilsTest.DRIVER_MYSQL)) {
			DBUtilsTest.requireTable(conn, "SAG_PK_IDENTITY");
			String saveOrUpdateSql = "insert into SAG_PK_IDENTITY (name,create_time,sallary) values(?,ifnull(?,'2015-01-01'),?)";
			try (PreparedStatement pst = conn.prepareStatement(saveOrUpdateSql)) {
				pst.setString(1, "chenrenfei");
				pst.setNull(2, java.sql.Types.DATE);
				pst.setLong(3, 1000);
				pst.executeUpdate();
			}
		}
	}

	@Test
	public void testCTESearch() throws Exception {
		StringBuilder query = new StringBuilder();
		query.append("with sag_dict_post as ");
		query.append("(");
		query.append("	select t0.DICT_TYPE_CODE,t0.DICT_KEY,t0.DICT_NAME,t0.ENABLED ");
		query.append("	from sag_dict_detail t0 where t0.enabled=? ");
		query.append("    and t0.DICT_TYPE_CODE=? ");
		query.append("),sag_tech_level as ");
		query.append("( ");
		query.append("	select t.DICT_TYPE_CODE,t.DICT_KEY,t.DICT_NAME,t.ENABLED  ");
		query.append("	from sag_dict_detail t where t.enabled=? ");
		query.append("    and t.DICT_TYPE_CODE=? ");
		query.append(") ");
		query.append("select t1.STAFF_ID,t1.STAFF_NAME,t2.DICT_NAME POST_NAME,t3.DICT_NAME TECH_NAME ");
		query.append(
				"from sys_staff_info t1 left join sag_dict_post t2 on t1.POST=t2.DICT_KEY left join sag_tech_level t3 ");
		query.append("on t1.TECH_LEVEL=t3.DICT_KEY ");
		query.append("where t1.STAFF_NAME like ?");
		query.append(" order by t1.STAFF_NAME");
		Object[] paramValues = { 1, "POST_TYPE", 1, "SEAT_SKILL_LEVEL", "王%" };
		try (Connection conn = DBUtilsTest.probeConnection("mysql", DBUtilsTest.DRIVER_MYSQL)) {
			DBUtilsTest.requireTable(conn, "sys_staff_info");
			DBUtilsTest.requireTable(conn, "sag_dict_detail");
			MySqlDialect dialect = new MySqlDialect();
			Long count = dialect.getCountBySql(null, null, query.toString(), paramValues, false,
					new QueryExecutorExtend(), conn, profile());
			System.err.println(count);
		}
	}

	@Test
	public void testSaveOrUpdate() throws Exception {
		String saveOrUpdateSql = "replace into SAG_TEST (STAFF_ID, NAME,CREATE_TIME) values(?,?,?)";
		try (Connection conn = DBUtilsTest.probeConnection("mysql", DBUtilsTest.DRIVER_MYSQL)) {
			DBUtilsTest.requireTable(conn, "SAG_TEST");
			List<List<Object>> datas = new ArrayList<>();
			for (int i = 0; i < 5; i++) {
				List<Object> row = new ArrayList<>();
				if ((i + 1) % 2 == 1) {
					row.add(i + 1);
					row.add(null);
				} else {
					row.add(null);
					row.add("chen" + i);
				}
				row.add(DateUtil.getNowTime());
				datas.add(row);
			}
			try (PreparedStatement pst = conn.prepareStatement(saveOrUpdateSql)) {
				for (List<Object> row : datas) {
					if (row.get(0) != null)
						pst.setInt(1, (Integer) row.get(0));
					else
						pst.setNull(1, java.sql.Types.INTEGER);
					if (row.get(1) != null)
						pst.setString(2, row.get(1).toString());
					else
						pst.setNull(2, java.sql.Types.VARCHAR);
					pst.setDate(3, DateUtil.getSqlDate(row.get(2)));
					pst.addBatch();
				}
				pst.executeBatch();
			}
		}
	}

	@Test
	public void testSqlServer() throws Exception {
		try (Connection conn = DBUtilsTest.probeConnection("sqlserver", DBUtilsTest.DRIVER_SQLSERVER)) {
			DBUtilsTest.requireTable(conn, "SYS_BIG_LOB");
			try (PreparedStatement pst = conn.prepareStatement("select * from SYS_BIG_LOB");
					ResultSet rs = pst.executeQuery()) {
				while (rs.next()) {
					System.err.println(rs.getString(1));
				}
			}
		}
	}

	/** 最小DBProfile连接档案:仅承载dbType/dialect,满足直调方言方法的用例构造 */
	private static DBProfile profile() {
		return new DBProfile(null, "mysql", DBType.MYSQL, null, 0, null, null, false);
	}
}