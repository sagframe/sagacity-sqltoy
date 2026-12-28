package org.sagacity.sqltoy.lambda;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.Serializable;
import java.lang.reflect.Field;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.config.annotation.Column;
import org.sagacity.sqltoy.config.annotation.Entity;
import org.sagacity.sqltoy.config.annotation.Id;
import org.sagacity.sqltoy.config.model.Translate;
import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.dao.impl.DefaultLightDaoImpl;
import org.sagacity.sqltoy.exception.DataAccessException;
import org.sagacity.sqltoy.lambda.engine.AbstractWhere;
import org.sagacity.sqltoy.lambda.join.JoinCol;
import org.sagacity.sqltoy.lambda.join.JoinContext;
import org.sagacity.sqltoy.model.Page;
import org.sagacity.sqltoy.model.inner.TranslateExtend;

/**
 * @description lambda组合查询(union/CTE/@fast)复用残留专项H2端到端测试:
 *              组合构建器重复find、find→count→findPage跨终端复用、执行后追加条件续号、
 *              共享成员跨外层复用与独立执行、递归成员标记/propagatedDbType渲染作用域复位、
 *              翻译定义clone不污染构建器,以及组合分支携带翻译/未投影列/distinct-groupBy补列等守卫。
 *              与LambdaCompositionH2Test(组合基础)、LambdaCompositionEdgeTest(渲染作用域)、
 *              LambdaCacheTranslateH2Test(翻译基础)、LambdaCrossReuseResidueH2Test(跨通道复用)互补,
 *              重点锁定"执行之后"的复用形态。仅测试,不改主代码。
 * @author zhongxuchen
 */
@DisplayName("lambda组合查询复用残留与缓存翻译H2专项")
public class LambdaCompositionReuseH2Test {

	private static final String URL = "jdbc:h2:mem:lambdacompov;DB_CLOSE_DELAY=-1";

	private static SqlToyContext context;
	private static LightDao lightDao;

	@BeforeAll
	public static void init() throws Exception {
		try (Connection conn = DriverManager.getConnection(URL, "sa", ""); Statement st = conn.createStatement()) {
			st.execute("drop table if exists cov_emp");
			st.execute("drop table if exists cov_dept");
			st.execute("drop table if exists cov_org");
			st.execute("create table cov_dept (dept_id int primary key, dept_name varchar(50), status int)");
			st.execute("create table cov_emp (id int primary key, name varchar(50), dept_id int, status int, level_code varchar(10))");
			st.execute("create table cov_org (id int primary key, pid int, name varchar(50))");
			st.execute("insert into cov_dept values (10,'研发部',1)");
			st.execute("insert into cov_dept values (20,'市场部',1)");
			st.execute("insert into cov_dept values (30,'后勤部',0)");
			st.execute("insert into cov_emp values (1,'张三',10,1,'A')");
			st.execute("insert into cov_emp values (2,'李四',10,1,'B')");
			st.execute("insert into cov_emp values (3,'王五',20,1,'A')");
			st.execute("insert into cov_emp values (4,'赵六',20,0,'B')");
			st.execute("insert into cov_emp values (5,'钱七',10,1,'A')");
			st.execute("insert into cov_emp values (6,'孙八',30,0,'B')");
			// 组织树:root→a,b; a→a1; b→b1(递归CTE全遍历5节点)
			st.execute("insert into cov_org values (1,null,'root')");
			st.execute("insert into cov_org values (2,1,'a')");
			st.execute("insert into cov_org values (3,1,'b')");
			st.execute("insert into cov_org values (4,2,'a1')");
			st.execute("insert into cov_org values (5,3,'b1')");
		}
		JdbcDataSource dataSource = new JdbcDataSource();
		dataSource.setURL(URL);
		dataSource.setUser("sa");
		context = new SqlToyContext();
		context.setDefaultDataSource(dataSource);
		// 翻译缓存配置与LambdaCacheTranslateH2Test同源:先注册translate配置再initialize,随后灌入缓存数据
		context.setTranslateConfig("classpath:translate/lambda-cache-translate.xml");
		context.initialize();
		HashMap<String, Object[]> status = new HashMap<>();
		status.put("1", new Object[] { "1", "在职" });
		status.put("0", new Object[] { "0", "离职" });
		context.getTranslateManager().putCacheData("dict_staff_status", null, status);
		HashMap<String, Object[]> level = new HashMap<>();
		level.put("A", new Object[] { "A", "高级" });
		level.put("B", new Object[] { "B", "初级" });
		context.getTranslateManager().putCacheData("dict_level", null, level);
		HashMap<String, Object[]> organ = new HashMap<>();
		organ.put("10", new Object[] { "10", "总部" });
		organ.put("20", new Object[] { "20", "分部" });
		organ.put("30", new Object[] { "30", "后勤" });
		context.getTranslateManager().putCacheData("dict_organ", null, organ);
		lightDao = new DefaultLightDaoImpl(context);
	}

	private static String norm(String sql) {
		return sql == null ? "" : sql.replaceAll("\\s+", " ").trim();
	}

	/**
	 * 反射读取成员的递归成员标记(渲染作用域结束后必须为false)
	 */
	private static boolean recursiveFlag(LambdaQuery<?> query) throws Exception {
		Field field = AbstractWhere.class.getDeclaredField("joinContext");
		field.setAccessible(true);
		JoinContext joinContext = (JoinContext) field.get(query);
		return joinContext.isRecursiveMember();
	}

	/**
	 * 反射读取成员上渲染期下发的执行库类型(渲染作用域结束后必须为null)
	 */
	private static Object propagatedDbType(LambdaQuery<?> query) throws Exception {
		Field field = LambdaQuery.class.getDeclaredField("propagatedDbType");
		field.setAccessible(true);
		return field.get(query);
	}

	// ==================== 一、union复用 ====================

	@Test
	@DisplayName("union组合重复find:SQL/参数快照稳定,分支propagatedDbType渲染后归零")
	public void unionRepeatedFindStable() throws Exception {
		LambdaQuery<CovEmp> q1 = lightDao.lambdaQuery(CovEmp.class).from(CovEmp.class)
				.select(JoinCol.of(CovEmp::getId).as("id"), JoinCol.of(CovEmp::getName).as("name"))
				.eq(CovEmp::getDeptId, 10);
		LambdaQuery<CovEmp> q2 = lightDao.lambdaQuery(CovEmp.class).from(CovEmp.class)
				.select(JoinCol.of(CovEmp::getId).as("id"), JoinCol.of(CovEmp::getName).as("name"))
				.eq(CovEmp::getDeptId, 20);
		q1.unionAll(q2).orderByAsc(CovEmp::getId);
		List<CovEmp> first = q1.find();
		assertEquals(5, first.size(), "dept10(1,2,5)+dept20(3,4)=5");
		assertEquals(1, first.get(0).getId().intValue(), "根排序作用于整个union结果");
		assertEquals(5, first.get(4).getId().intValue());
		String sql1 = norm(q1.getSql());
		Map<String, Object> params1 = q1.getParams();
		List<CovEmp> second = q1.find();
		assertEquals(5, second.size(), "重复find结果一致");
		assertEquals(sql1, norm(q1.getSql()), "重复执行SQL必须稳定(参数序号不漂移)");
		assertEquals(params1, q1.getParams(), "重复执行参数快照必须稳定");
		assertEquals(10, params1.get("p1"));
		assertEquals(20, params1.get("p2"));
		assertNull(propagatedDbType(q2), "渲染结束后分支上的下发库类型必须归零");
	}

	@Test
	@DisplayName("union根find→count→findPage→find:跨终端复用无残留,根翻译只作用于数据查询")
	public void unionFindCountPageSequenceWithTranslate() {
		LambdaQuery<CovEmp> q1 = lightDao.lambdaQuery(CovEmp.class).from(CovEmp.class)
				.select(JoinCol.of(CovEmp::getId).as("id"), JoinCol.of(CovEmp::getLevelCode).as("levelCode"))
				.eq(CovEmp::getDeptId, 10);
		LambdaQuery<CovEmp> q2 = lightDao.lambdaQuery(CovEmp.class).from(CovEmp.class)
				.select(JoinCol.of(CovEmp::getId).as("id"), JoinCol.of(CovEmp::getLevelCode).as("levelCode"))
				.eq(CovEmp::getDeptId, 20);
		q1.union(q2).translate("dict_level", CovEmp::getLevelCode).orderByAsc(CovEmp::getId);
		List<CovEmp> first = q1.find();
		assertEquals(5, first.size());
		assertEquals("高级", first.get(0).getLevelCode(), "union最终结果集原地翻译(id1=A)");
		assertEquals("初级", first.get(1).getLevelCode(), "id2=B");
		assertEquals(5L, q1.count(), "count不携带翻译且计数正确");
		Page<CovEmp> page = q1.findPage(new Page(2, 1));
		assertEquals(5L, page.getRecordCount());
		assertEquals(2, page.getRows().size());
		assertEquals("高级", ((CovEmp) page.getRows().get(0)).getLevelCode(), "当页数据同样翻译");
		assertEquals("初级", ((CovEmp) page.getRows().get(1)).getLevelCode());
		List<CovEmp> again = q1.find();
		assertEquals(5, again.size(), "count/findPage之后find不受污染");
		assertEquals("高级", again.get(0).getLevelCode(), "翻译定义clone未被执行期改写污染");
		assertEquals("初级", again.get(1).getLevelCode());
	}

	@Test
	@DisplayName("union根last(limit)作用于整个union结果而非单分支")
	public void unionRootLastAppliesToWhole() {
		LambdaQuery<CovEmp> q1 = lightDao.lambdaQuery(CovEmp.class).from(CovEmp.class)
				.select(JoinCol.of(CovEmp::getId).as("id"), JoinCol.of(CovEmp::getName).as("name"))
				.eq(CovEmp::getDeptId, 10);
		LambdaQuery<CovEmp> q2 = lightDao.lambdaQuery(CovEmp.class).from(CovEmp.class)
				.select(JoinCol.of(CovEmp::getId).as("id"), JoinCol.of(CovEmp::getName).as("name"))
				.eq(CovEmp::getDeptId, 20);
		q1.unionAll(q2).orderByDesc(CovEmp::getId).last("limit 2");
		// 组合查询getSql须在装配后(先find触发assemble级联成员),再检视SQL形态
		List<CovEmp> rows = q1.find();
		String sql = norm(q1.getSql());
		assertTrue(sql.contains(" UNION ALL "), sql);
		assertTrue(sql.endsWith("ORDER BY id DESC limit 2"), "根排序+limit必须位于union之后: " + sql);
		assertEquals(2, rows.size(), "limit作用于整个union结果");
		assertEquals(5, rows.get(0).getId().intValue());
		assertEquals(4, rows.get(1).getId().intValue());
	}

	@Test
	@DisplayName("union分支自带orderBy+last包裹执行,包裹后count仍正确")
	public void unionBranchOwnOrderWrappedAndCount() {
		LambdaQuery<CovEmp> q1 = lightDao.lambdaQuery(CovEmp.class).from(CovEmp.class)
				.select(JoinCol.of(CovEmp::getId).as("id"), JoinCol.of(CovEmp::getName).as("name"))
				.eq(CovEmp::getDeptId, 10);
		LambdaQuery<CovEmp> q2 = lightDao.lambdaQuery(CovEmp.class).from(CovEmp.class)
				.select(JoinCol.of(CovEmp::getId).as("id"), JoinCol.of(CovEmp::getName).as("name"))
				.eq(CovEmp::getDeptId, 20).orderByAsc(CovEmp::getId).last("limit 1");
		q1.unionAll(q2);
		// 组合查询getSql须在装配后(先find触发assemble级联成员),再检视SQL形态
		List<CovEmp> rows = q1.find();
		String sql = norm(q1.getSql());
		assertTrue(sql.contains("UNION ALL (SELECT"), "自带排序/limit的分支必须包裹: " + sql);
		assertEquals(4, rows.size(), "dept10三行+第二分支limit1一行");
		Set<Integer> ids = rows.stream().map(CovEmp::getId).collect(Collectors.toSet());
		assertTrue(ids.contains(3), "第二分支按id升序取首条=3");
		assertFalse(ids.contains(4), "第二分支limit1不得带出4");
		assertEquals(4L, q1.count(), "包裹分支后count口径不变");
	}

	@Test
	@DisplayName("union两侧投影列数不一致:数据库层响亮拒绝(框架无结果类型一致性守卫)")
	public void unionColumnCountMismatchFailsLoudly() {
		LambdaQuery<CovEmp> q1 = lightDao.lambdaQuery(CovEmp.class).from(CovEmp.class)
				.select(JoinCol.of(CovEmp::getId).as("id"), JoinCol.of(CovEmp::getName).as("name"))
				.eq(CovEmp::getDeptId, 10);
		LambdaQuery<CovEmp> q2 = lightDao.lambdaQuery(CovEmp.class).from(CovEmp.class)
				.select(JoinCol.of(CovEmp::getId).as("id")).eq(CovEmp::getDeptId, 20);
		q1.unionAll(q2);
		assertThrows(DataAccessException.class, q1::find, "列数不一致的union必须失败而非静默出错");
	}

	// ==================== 二、CTE复用 ====================

	@Test
	@DisplayName("CTE外层find后追加条件再find:新条件续号不撞CTE参数")
	public void cteOuterAppendConditionAfterFind() {
		LambdaQuery<CovDept> inner = lightDao.lambdaQuery(CovDept.class).from(CovDept.class)
				.select(JoinCol.of(CovDept::getDeptId).as("deptId"), JoinCol.of(CovDept::getDeptName).as("deptName"))
				.eq(CovDept::getStatus, 1);
		LambdaQuery<CovDeptCteVO> outer = lightDao.lambdaQuery(CovDeptCteVO.class).with("d", inner).fromCte("d");
		List<CovDeptCteVO> first = outer.find();
		assertEquals(2, first.size(), "status1的部门:研发部/市场部");
		outer.eq(CovDeptCteVO::getDeptId, 10);
		List<CovDeptCteVO> second = outer.find();
		assertEquals(1, second.size(), "追加条件后只剩研发部");
		assertEquals("研发部", second.get(0).getDeptName());
		Map<String, Object> params = outer.getParams();
		assertEquals(1, params.get("p1"), "CTE内层参数保持p1");
		assertEquals(10, params.get("p2"), "外层追加条件续号p2,不得回退从p1起号");
		assertTrue(norm(outer.getSql()).contains(":p2"), outer.getSql());
		assertEquals(1, outer.find().size(), "再次find结果稳定");
	}

	@Test
	@DisplayName("多CTE逗号串联+CTE引用在先CTE:重复find参数快照稳定")
	public void multiCteChainRepeatedFind() {
		LambdaQuery<CovDept> a = lightDao.lambdaQuery(CovDept.class).from(CovDept.class)
				.select(JoinCol.of(CovDept::getDeptId).as("deptId"), JoinCol.of(CovDept::getDeptName).as("deptName"))
				.eq(CovDept::getStatus, 1);
		LambdaQuery<CovDeptCteVO> b = lightDao.lambdaQuery(CovDeptCteVO.class).fromCte("a")
				.select(JoinCol.of(CovDeptCteVO::getDeptId).as("deptId"),
						JoinCol.of(CovDeptCteVO::getDeptName).as("deptName"))
				.eq(CovDeptCteVO::getDeptId, 10);
		LambdaQuery<CovDeptCteVO> outer = lightDao.lambdaQuery(CovDeptCteVO.class).with("a", a).with("b", b)
				.fromCte("b").eq(CovDeptCteVO::getDeptName, "研发部");
		List<CovDeptCteVO> first = outer.find();
		assertEquals(1, first.size());
		assertEquals(10, first.get(0).getDeptId().intValue());
		String sql1 = norm(outer.getSql());
		assertTrue(sql1.startsWith("WITH a AS (SELECT"), sql1);
		assertTrue(sql1.contains("), b AS (SELECT"), sql1);
		Map<String, Object> params1 = outer.getParams();
		assertEquals(1, params1.get("p1"));
		assertEquals(10, params1.get("p2"));
		assertEquals("研发部", params1.get("p3"));
		assertEquals(1, outer.find().size());
		assertEquals(sql1, norm(outer.getSql()), "多CTE重复渲染SQL稳定");
		assertEquals(params1, outer.getParams(), "多CTE重复执行参数稳定");
	}

	@Test
	@DisplayName("共享成员跨两个外层复用+中间独立执行:结果正确且无脏状态残留")
	public void sharedMemberAcrossOutersAndStandalone() throws Exception {
		LambdaQuery<CovEmp> shared = lightDao.lambdaQuery(CovEmp.class).from(CovEmp.class)
				.select(JoinCol.of(CovEmp::getId).as("id"), JoinCol.of(CovEmp::getName).as("name"))
				.eq(CovEmp::getDeptId, 20);
		// 外层1:shared作为union分支(参数在assemble期统一续号,shared得p2)
		LambdaQuery<CovEmp> outer1 = lightDao.lambdaQuery(CovEmp.class).from(CovEmp.class)
				.select(JoinCol.of(CovEmp::getId).as("id"), JoinCol.of(CovEmp::getName).as("name"))
				.eq(CovEmp::getDeptId, 10).unionAll(shared).orderByAsc(CovEmp::getId);
		List<CovEmp> rows1 = outer1.find();
		assertEquals(5, rows1.size());
		assertEquals(1, rows1.get(0).getId().intValue());
		// 成员独立执行:已装配的p2参数与自身SQL自洽
		List<CovEmp> standalone = shared.find();
		assertEquals(2, standalone.size(), "shared独立执行=dept20两行");
		Set<Integer> standaloneIds = standalone.stream().map(CovEmp::getId).collect(Collectors.toSet());
		assertTrue(standaloneIds.contains(3) && standaloneIds.contains(4));
		// 外层2:同一shared改作CTE内层,外层条件续号p3
		LambdaQuery<CovEmp> outer2 = lightDao.lambdaQuery(CovEmp.class).with("s", shared).fromCte("s")
				.select(JoinCol.of(CovEmp::getId).as("id"), JoinCol.of(CovEmp::getName).as("name"))
				.eq(CovEmp::getId, 3);
		List<CovEmp> rows2 = outer2.find();
		assertEquals(1, rows2.size());
		assertEquals("王五", rows2.get(0).getName());
		Map<String, Object> params2 = outer2.getParams();
		assertEquals(20, params2.get("p2"), "shared冻结参数保持p2=20");
		assertEquals(3, params2.get("p3"), "外层2条件续号p3");
		assertNull(propagatedDbType(shared), "跨外层复用后成员下发库类型必须归零");
	}

	@Test
	@DisplayName("已执行成员复用为后置CTE:冻结参数名与在先CTE撞号须响亮失败(复用残留边界)")
	public void sharedMemberFrozenParamCollisionFailsLoudly() {
		LambdaQuery<CovDept> shared = lightDao.lambdaQuery(CovDept.class).from(CovDept.class)
				.select(JoinCol.of(CovDept::getDeptId).as("deptId"), JoinCol.of(CovDept::getDeptName).as("deptName"))
				.eq(CovDept::getStatus, 1);
		LambdaQuery<CovDeptCteVO> outer1 = lightDao.lambdaQuery(CovDeptCteVO.class).with("s", shared).fromCte("s");
		assertEquals(2, outer1.find().size(), "首次组合shared冻结为p1=1");
		LambdaQuery<CovDept> other = lightDao.lambdaQuery(CovDept.class).from(CovDept.class)
				.select(JoinCol.of(CovDept::getDeptId).as("deptId")).eq(CovDept::getDeptId, 30);
		LambdaQuery<CovDeptCteVO> outer2 = lightDao.lambdaQuery(CovDeptCteVO.class).with("f", other)
				.with("s2", shared).fromCte("s2");
		// other先装配占p1=30,shared已冻结p1=1且assemble只续未来序号不改写已固化参数名→合并冲突。
		// 当前实现响亮失败(不静默覆盖);若两值恰好相同则静默共用,属复用残留疑似缺陷,见测试报告。
		DataAccessException ex = assertThrows(DataAccessException.class, outer2::find);
		assertTrue(ex.getMessage().contains("Duplicate named parameter"), ex.getMessage());
	}

	@Test
	@DisplayName("执行后向CTE内层追加条件:与外层冻结参数撞号须响亮失败(复用残留边界)")
	public void cteInnerAppendAfterExecutionCollisionFailsLoudly() {
		LambdaQuery<CovDept> inner = lightDao.lambdaQuery(CovDept.class).from(CovDept.class)
				.select(JoinCol.of(CovDept::getDeptId).as("deptId"), JoinCol.of(CovDept::getDeptName).as("deptName"))
				.eq(CovDept::getStatus, 1);
		LambdaQuery<CovDeptCteVO> outer = lightDao.lambdaQuery(CovDeptCteVO.class).with("d", inner).fromCte("d")
				.eq(CovDeptCteVO::getDeptName, "研发部");
		assertEquals(1, outer.find().size(), "首次执行:内层p1=1,外层p2=研发部");
		inner.eq(CovDept::getDeptId, 20);
		// 内层续号得p2=20,与外层已冻结的p2=研发部撞号;外层序号不会反向传播给内层。
		// 当前实现响亮失败而非静默错果,属复用残留疑似缺陷,见测试报告。
		DataAccessException ex = assertThrows(DataAccessException.class, outer::find);
		assertTrue(ex.getMessage().contains("Duplicate named parameter"), ex.getMessage());
	}

	// ==================== 三、递归CTE复用 ====================

	@Test
	@DisplayName("withRecursive重复find:结果/SQL稳定,递归成员标记与下发库类型渲染后复位")
	public void recursiveRepeatedFindAndMemberReset() throws Exception {
		LambdaQuery<CovTreeVO> anchor = lightDao.lambdaQuery(CovTreeVO.class).from(CovOrg.class)
				.select(JoinCol.of(CovOrg::getId).as("id"), JoinCol.of(CovOrg::getPid).as("pid"),
						JoinCol.of(CovOrg::getName).as("name"))
				.isNull(CovOrg::getPid);
		assertEquals(1, anchor.find().size(), "anchor组合前可独立执行(root)");
		// 递归分支必须innerJoin(leftJoin无子也产行致递归不终止)
		LambdaQuery<CovTreeVO> rec = lightDao.lambdaQuery(CovTreeVO.class).fromCte("rtree")
				.innerJoin(CovOrg.class).on(CovOrg::getPid, CovTreeVO::getId)
				.select(JoinCol.of(CovOrg::getId).as("id"), JoinCol.of(CovOrg::getPid).as("pid"),
						JoinCol.of(CovOrg::getName).as("name"));
		LambdaQuery<CovTreeVO> inner = anchor.unionAll(rec);
		LambdaQuery<CovTreeVO> q = lightDao.lambdaQuery(CovTreeVO.class)
				.withRecursive("rtree", inner, "id", "pid", "name").fromCte("rtree");
		List<CovTreeVO> first = q.find();
		assertEquals(5, first.size(), "root,a,b,a1,b1全遍历");
		String sql1 = norm(q.getSql());
		assertTrue(sql1.startsWith("WITH RECURSIVE rtree (id, pid, name) AS ("), sql1);
		List<CovTreeVO> second = q.find();
		assertEquals(5, second.size(), "递归组合重复find结果一致");
		assertEquals(sql1, norm(q.getSql()), "递归组合重复渲染SQL稳定");
		assertFalse(recursiveFlag(rec), "渲染结束后递归成员标记必须复位");
		assertNull(propagatedDbType(rec), "渲染结束后递归成员下发库类型必须归零");
		assertNull(propagatedDbType(anchor), "anchor同样归零");
		// 成员复用为独立查询:H2下SQL形态正常(显式INNER JOIN,非DB2逗号隐式形态)
		String recSql = norm(rec.getSql());
		assertTrue(recSql.contains("FROM rtree"), recSql);
		assertTrue(recSql.contains("INNER JOIN"), "独立渲染须保持显式INNER JOIN: " + recSql);
		assertFalse(recursiveFlag(rec), "独立渲染后标记仍为false");
	}

	@Test
	@DisplayName("withRecursive注册后再追加union递归成员:渲染期动态标记覆盖,H2执行正常")
	public void recursiveLateUnionMemberStillMarked() throws Exception {
		LambdaQuery<CovTreeVO> anchor = lightDao.lambdaQuery(CovTreeVO.class).from(CovOrg.class)
				.select(JoinCol.of(CovOrg::getId).as("id"), JoinCol.of(CovOrg::getPid).as("pid"),
						JoinCol.of(CovOrg::getName).as("name"))
				.isNull(CovOrg::getPid);
		LambdaQuery<CovTreeVO> q = lightDao.lambdaQuery(CovTreeVO.class)
				.withRecursive("rtree2", anchor, "id", "pid", "name").fromCte("rtree2");
		// 注册之后才追加递归成员:静态标记会漏标,渲染期动态标记必须覆盖
		LambdaQuery<CovTreeVO> rec = lightDao.lambdaQuery(CovTreeVO.class).fromCte("rtree2")
				.innerJoin(CovOrg.class).on(CovOrg::getPid, CovTreeVO::getId)
				.select(JoinCol.of(CovOrg::getId).as("id"), JoinCol.of(CovOrg::getPid).as("pid"),
						JoinCol.of(CovOrg::getName).as("name"));
		anchor.unionAll(rec);
		assertEquals(5, q.find().size(), "后追加递归成员仍全遍历");
		assertFalse(recursiveFlag(rec), "渲染结束后后追加成员标记同样复位");
		assertEquals(5, q.find().size(), "重复find稳定");
		assertFalse(recursiveFlag(rec));
	}

	// ==================== 四、@fast复用 ====================

	@Test
	@DisplayName("fromFast内层复用:外层find→内层独立find→count→findPage→find全终端无残留")
	public void fromFastInnerReuseAcrossTerminals() throws Exception {
		LambdaQuery<CovEmp> inner = lightDao.lambdaQuery(CovEmp.class).from(CovEmp.class)
				.select(JoinCol.raw("*")).eq(CovEmp::getStatus, 1).orderByDesc(CovEmp::getId);
		LambdaQuery<CovEmp> outer = lightDao.lambdaQuery(CovEmp.class).fromFast(inner, "t1");
		List<CovEmp> first = outer.find();
		assertEquals(4, first.size(), "status1四人");
		String sql1 = norm(outer.getSql());
		assertTrue(sql1.contains("FROM @fast(SELECT"), sql1);
		assertTrue(sql1.contains(") t1"), sql1);
		// 内层独立执行(已被forceJoinChannel,渲染完整SELECT)
		assertEquals(4, inner.find().size(), "内层独立find不受外层组合污染");
		assertEquals(4L, outer.count(), "@fast的count用内层简化SQL");
		Page<CovEmp> page = outer.findPage(new Page(2, 1));
		assertEquals(4L, page.getRecordCount());
		assertEquals(2, page.getRows().size(), "分页下推取当页两行");
		List<CovEmp> again = outer.find();
		assertEquals(4, again.size(), "跨终端复用后find结果一致");
		assertEquals(sql1, norm(outer.getSql()), "重复渲染@fast SQL稳定(内层字符串每次重算不冻结)");
		assertEquals(1, outer.getParams().get("p1"));
		// 同一内层换别名被第二个外层复用
		LambdaQuery<CovEmp> outer2 = lightDao.lambdaQuery(CovEmp.class).fromFast(inner, "t2").eq(CovEmp::getDeptId, 10);
		assertEquals(3, outer2.find().size(), "第二外层复用内层:dept10且status1三人");
		assertEquals(10, outer2.getParams().get("p2"), "内层冻结p1,第二外层条件续号p2");
		assertNull(propagatedDbType(inner), "复用结束后内层下发库类型归零");
	}

	@Test
	@DisplayName("fromFast别名占用sqd/sqN命名域:大小写不敏感快速失败")
	public void fromFastAliasNamespaceGuard() {
		LambdaQuery<CovEmp> inner = lightDao.lambdaQuery(CovEmp.class).from(CovEmp.class).select(JoinCol.raw("*"));
		assertThrows(DataAccessException.class, () -> lightDao.lambdaQuery(CovEmp.class).fromFast(inner, "sqd"),
				"sqd为EXISTS改写别名,不得占用");
		assertThrows(DataAccessException.class, () -> lightDao.lambdaQuery(CovEmp.class).fromFast(inner, "SQD"),
				"sqd守卫大小写不敏感");
		assertThrows(DataAccessException.class, () -> lightDao.lambdaQuery(CovEmp.class).fromFast(inner, "sq12"),
				"sqN多位数字同样在守卫范围内");
	}

	// ==================== 五、翻译复用与组合守卫 ====================

	@Test
	@DisplayName("单表translate重复find+中间count:翻译定义不被执行期改写污染")
	public void singleTableTranslateRepeatedFind() {
		LambdaQuery<CovEmp> q = lightDao.lambdaQuery(CovEmp.class)
				.translate("dict_staff_status", CovEmp::getStatus, CovEmp::getStatusName).orderByAsc(CovEmp::getId);
		List<CovEmp> first = q.find();
		assertEquals(6, first.size());
		assertEquals("在职", first.get(0).getStatusName());
		assertEquals("离职", first.get(3).getStatusName(), "id4status0");
		assertEquals(6L, q.count(), "count不携带翻译");
		List<CovEmp> second = q.find();
		assertEquals(6, second.size());
		assertEquals("在职", second.get(0).getStatusName(), "count之后翻译仍生效");
		assertEquals("离职", second.get(3).getStatusName());
		TranslateExtend extend = q.getTranslates().get(0).getExtend();
		assertEquals("statusname", extend.column, "构建器上的翻译定义保持原样(setColumn登记即转小写)");
		assertEquals("status", extend.keyColumn);
		assertThrows(UnsupportedOperationException.class, () -> q.getTranslates().clear(),
				"getTranslates为不可变视图,防止绕过校验破坏组合约束");
	}

	@Test
	@DisplayName("translates保存即clone:调用方事后修改Translate对象不污染构建器")
	public void translateCallerMutationIsolated() {
		Translate translate = new Translate("dict_staff_status").setKeyColumn("status").setColumn("statusName");
		LambdaQuery<CovEmp> q = lightDao.lambdaQuery(CovEmp.class).translates(translate).orderByAsc(CovEmp::getId);
		translate.setColumn("hacked");
		translate.setKeyColumn("hackedKey");
		List<CovEmp> rows = q.find();
		assertEquals(6, rows.size());
		assertEquals("在职", rows.get(0).getStatusName(), "构建器持有的是clone,不受调用方修改影响");
		assertEquals("statusname", q.getTranslates().get(0).getExtend().column);
	}

	@Test
	@DisplayName("同列原地翻译重复find:执行期column改写发生在clone上,构建器零污染")
	public void sameColumnTranslateRepeatedFind() {
		LambdaQuery<CovEmp> q = lightDao.lambdaQuery(CovEmp.class).translate("dict_level", CovEmp::getLevelCode)
				.orderByAsc(CovEmp::getId);
		List<CovEmp> first = q.find();
		assertEquals("高级", first.get(0).getLevelCode(), "A原地翻译为高级");
		assertEquals("初级", first.get(1).getLevelCode(), "B原地翻译为初级");
		assertEquals(6L, q.count());
		List<CovEmp> second = q.find();
		assertEquals("高级", second.get(0).getLevelCode(), "重复find原地翻译仍命中");
		assertEquals("初级", second.get(1).getLevelCode());
		assertEquals("levelcode", q.getTranslates().get(0).getExtend().column, "同列翻译定义未被执行期改写(setColumn登记即转小写)");
	}

	@Test
	@DisplayName("join通道原地翻译重复find+findPage:列在投影中,翻译稳定")
	public void joinTranslateRepeatedFindAndPage() {
		LambdaQuery<CovEmp> q = lightDao.lambdaQuery(CovEmp.class).leftJoin(CovDept.class)
				.on(CovEmp::getDeptId, CovDept::getDeptId)
				.select(JoinCol.of(CovEmp::getId).as("id"), JoinCol.of(CovEmp::getLevelCode).as("levelCode"))
				.translate("dict_level", CovEmp::getLevelCode).eq(CovDept::getStatus, 1).eq(CovEmp::getId, 1);
		List<CovEmp> first = q.find();
		assertEquals(1, first.size());
		assertEquals("高级", first.get(0).getLevelCode());
		List<CovEmp> second = q.find();
		assertEquals("高级", second.get(0).getLevelCode(), "join翻译重复find不失效");
		Page<CovEmp> page = q.findPage(new Page(1, 1));
		assertEquals(1L, page.getRecordCount());
		assertEquals("高级", ((CovEmp) page.getRows().get(0)).getLevelCode(), "join分页当页翻译");
	}

	@Test
	@DisplayName("CTE消费端翻译:内层只贡献SQL,外层fromCte原地翻译+重复find稳定")
	public void cteConsumerTranslateRepeatedFind() {
		LambdaQuery<CovEmp> inner = lightDao.lambdaQuery(CovEmp.class).from(CovEmp.class)
				.select(JoinCol.of(CovEmp::getId).as("id"), JoinCol.of(CovEmp::getLevelCode).as("levelCode"))
				.eq(CovEmp::getStatus, 1);
		LambdaQuery<CovEmpCteVO> outer = lightDao.lambdaQuery(CovEmpCteVO.class).with("e", inner).fromCte("e")
				.select(JoinCol.of(CovEmpCteVO::getId).as("id"), JoinCol.of(CovEmpCteVO::getLevelCode).as("levelCode"))
				.translate("dict_level", CovEmpCteVO::getLevelCode);
		List<CovEmpCteVO> first = outer.find();
		assertEquals(4, first.size(), "status1四人");
		long senior = first.stream().filter(r -> "高级".equals(r.getLevelCode())).count();
		assertEquals(3, senior, "A三人翻译为高级");
		assertEquals(4L, outer.count(), "count不携带翻译");
		List<CovEmpCteVO> second = outer.find();
		assertEquals(4, second.size());
		assertEquals(3, second.stream().filter(r -> "高级".equals(r.getLevelCode())).count(),
				"CTE消费端翻译重复find稳定");
	}

	@Test
	@DisplayName("fromFast外层翻译:内层无翻译,外层原地翻译重复find稳定")
	public void fromFastOuterTranslateRepeatedFind() {
		LambdaQuery<CovEmp> inner = lightDao.lambdaQuery(CovEmp.class).from(CovEmp.class).select(JoinCol.raw("*"))
				.eq(CovEmp::getStatus, 1);
		LambdaQuery<CovEmp> outer = lightDao.lambdaQuery(CovEmp.class).fromFast(inner, "t1")
				.translate("dict_level", CovEmp::getLevelCode);
		List<CovEmp> first = outer.find();
		assertEquals(4, first.size());
		assertEquals(3, first.stream().filter(r -> "高级".equals(r.getLevelCode())).count());
		List<CovEmp> second = outer.find();
		assertEquals(4, second.size());
		assertEquals(3, second.stream().filter(r -> "高级".equals(r.getLevelCode())).count(),
				"@fast外层翻译重复find稳定");
	}

	@Test
	@DisplayName("CTE内层携带翻译:with/withRecursive声明期快速失败")
	public void cteInnerTranslateDeclarationGuard() {
		LambdaQuery<CovEmp> inner = lightDao.lambdaQuery(CovEmp.class)
				.translate("dict_staff_status", CovEmp::getStatus, CovEmp::getStatusName);
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(CovEmp.class).with("x", inner),
				"CTE内层不得携带翻译");
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(CovTreeVO.class).withRecursive("x", inner, "id"),
				"递归CTE内层不得携带翻译");
	}

	@Test
	@DisplayName("组合之后才给CTE内层设置翻译:执行期拦截不得静默丢弃")
	public void cteInnerTranslateAfterCompositionGuard() {
		LambdaQuery<CovDept> inner = lightDao.lambdaQuery(CovDept.class).from(CovDept.class)
				.select(JoinCol.of(CovDept::getDeptId).as("deptId")).eq(CovDept::getStatus, 1);
		LambdaQuery<CovDeptCteVO> outer = lightDao.lambdaQuery(CovDeptCteVO.class).with("d", inner).fromCte("d");
		inner.translate("dict_organ", CovDept::getDeptId, CovDept::getDeptName);
		assertThrows(DataAccessException.class, outer::find, "声明期之后补设的CTE内层翻译须执行期拒绝");
	}

	@Test
	@DisplayName("嵌套union分支(分支的分支)携带翻译:执行期递归校验拦截")
	public void nestedUnionBranchTranslateGuard() {
		LambdaQuery<CovEmp> b2 = lightDao.lambdaQuery(CovEmp.class).eq(CovEmp::getDeptId, 30);
		LambdaQuery<CovEmp> b1 = lightDao.lambdaQuery(CovEmp.class).eq(CovEmp::getDeptId, 20).union(b2);
		LambdaQuery<CovEmp> root = lightDao.lambdaQuery(CovEmp.class).eq(CovEmp::getDeptId, 10).union(b1);
		b2.translate("dict_staff_status", CovEmp::getStatus, CovEmp::getStatusName);
		assertThrows(DataAccessException.class, root::find, "嵌套分支的翻译须被递归校验拦截");
	}

	@Test
	@DisplayName("组合之后才给@fast内层设置翻译:执行期拦截")
	public void fromFastInnerTranslateAfterCompositionGuard() {
		LambdaQuery<CovEmp> inner = lightDao.lambdaQuery(CovEmp.class).from(CovEmp.class).select(JoinCol.raw("*"))
				.eq(CovEmp::getStatus, 1);
		LambdaQuery<CovEmp> outer = lightDao.lambdaQuery(CovEmp.class).fromFast(inner, "t1");
		inner.translate("dict_staff_status", CovEmp::getStatus, CovEmp::getStatusName);
		assertThrows(DataAccessException.class, outer::find, "声明期之后补设的@fast内层翻译须执行期拒绝");
	}

	@Test
	@DisplayName("groupBy+key→target补列翻译:非分组列快速失败")
	public void groupByAppendTranslateGuard() {
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(CovEmp.class).select(CovEmp::getDeptId).groupBy(CovEmp::getDeptId)
						.translate("dict_staff_status", CovEmp::getStatus, CovEmp::getStatusName).find(),
				"补列式翻译在groupBy下成为非分组列,须快速失败");
	}

	@Test
	@DisplayName("join通道distinct+同列原地翻译:不补列放行,去重后翻译正确")
	public void joinDistinctInPlaceTranslateAllowed() {
		LambdaQuery<CovEmp> q = lightDao.lambdaQuery(CovEmp.class)
				.select(JoinCol.of(CovEmp::getLevelCode).as("levelCode")).distinct()
				.translate("dict_level", CovEmp::getLevelCode);
		List<CovEmp> rows = q.find();
		assertEquals(2, rows.size(), "level_code去重后A/B两行");
		Set<String> names = rows.stream().map(CovEmp::getLevelCode).collect(Collectors.toSet());
		assertTrue(names.contains("高级") && names.contains("初级"), "去重结果原地翻译: " + names);
	}

	// ==================== 实体与VO ====================

	@Entity(tableName = "cov_emp")
	public static class CovEmp implements Serializable {
		private static final long serialVersionUID = 1L;
		@Id
		@Column(name = "ID")
		private Integer id;
		@Column(name = "NAME")
		private String name;
		@Column(name = "DEPT_ID")
		private Integer deptId;
		@Column(name = "STATUS")
		private Integer status;
		@Column(name = "LEVEL_CODE")
		private String levelCode;
		/**
		 * 非表字段:仅承接缓存翻译结果
		 */
		private String statusName;

		public Integer getId() {
			return id;
		}

		public void setId(Integer id) {
			this.id = id;
		}

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}

		public Integer getDeptId() {
			return deptId;
		}

		public void setDeptId(Integer deptId) {
			this.deptId = deptId;
		}

		public Integer getStatus() {
			return status;
		}

		public void setStatus(Integer status) {
			this.status = status;
		}

		public String getLevelCode() {
			return levelCode;
		}

		public void setLevelCode(String levelCode) {
			this.levelCode = levelCode;
		}

		public String getStatusName() {
			return statusName;
		}

		public void setStatusName(String statusName) {
			this.statusName = statusName;
		}
	}

	@Entity(tableName = "cov_dept")
	public static class CovDept implements Serializable {
		private static final long serialVersionUID = 1L;
		@Id
		@Column(name = "DEPT_ID")
		private Integer deptId;
		@Column(name = "DEPT_NAME")
		private String deptName;
		@Column(name = "STATUS")
		private Integer status;

		public Integer getDeptId() {
			return deptId;
		}

		public void setDeptId(Integer deptId) {
			this.deptId = deptId;
		}

		public String getDeptName() {
			return deptName;
		}

		public void setDeptName(String deptName) {
			this.deptName = deptName;
		}

		public Integer getStatus() {
			return status;
		}

		public void setStatus(Integer status) {
			this.status = status;
		}
	}

	@Entity(tableName = "cov_org")
	public static class CovOrg implements Serializable {
		private static final long serialVersionUID = 1L;
		@Id
		@Column(name = "ID")
		private Integer id;
		@Column(name = "PID")
		private Integer pid;
		@Column(name = "NAME")
		private String name;

		public Integer getId() {
			return id;
		}

		public void setId(Integer id) {
			this.id = id;
		}

		public Integer getPid() {
			return pid;
		}

		public void setPid(Integer pid) {
			this.pid = pid;
		}

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}
	}

	/**
	 * CTE结果VO:列名与CTE输出别名(deptId/deptName)对齐,验证fromCte的VO映射
	 */
	@Entity(tableName = "cov_dept")
	public static class CovDeptCteVO implements Serializable {
		private static final long serialVersionUID = 1L;
		@Id
		@Column(name = "DEPTID")
		private Integer deptId;
		@Column(name = "DEPTNAME")
		private String deptName;

		public Integer getDeptId() {
			return deptId;
		}

		public void setDeptId(Integer deptId) {
			this.deptId = deptId;
		}

		public String getDeptName() {
			return deptName;
		}

		public void setDeptName(String deptName) {
			this.deptName = deptName;
		}
	}

	/**
	 * CTE结果VO:列名与CTE输出别名(id/levelCode)对齐,供CTE消费端原地翻译
	 */
	@Entity(tableName = "cov_emp")
	public static class CovEmpCteVO implements Serializable {
		private static final long serialVersionUID = 1L;
		@Id
		@Column(name = "ID")
		private Integer id;
		@Column(name = "LEVELCODE")
		private String levelCode;

		public Integer getId() {
			return id;
		}

		public void setId(Integer id) {
			this.id = id;
		}

		public String getLevelCode() {
			return levelCode;
		}

		public void setLevelCode(String levelCode) {
			this.levelCode = levelCode;
		}
	}

	/**
	 * 递归CTE结果VO(列与CTE输出别名id/pid/name对齐)
	 */
	@Entity(tableName = "cov_org")
	public static class CovTreeVO implements Serializable {
		private static final long serialVersionUID = 1L;
		@Id
		@Column(name = "ID")
		private Integer id;
		@Column(name = "PID")
		private Integer pid;
		@Column(name = "NAME")
		private String name;

		public Integer getId() {
			return id;
		}

		public void setId(Integer id) {
			this.id = id;
		}

		public Integer getPid() {
			return pid;
		}

		public void setPid(Integer pid) {
			this.pid = pid;
		}

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}
	}
}
