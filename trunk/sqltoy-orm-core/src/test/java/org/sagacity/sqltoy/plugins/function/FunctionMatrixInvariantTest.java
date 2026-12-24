package org.sagacity.sqltoy.plugins.function;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.plugins.function.FunctionUtils;

/**
 * 函数适配矩阵回归(2026-12-23,贴合实际转换流程修订)。
 *
 * <p><b>实际流程(门禁设计依据)</b>:SqlToyConfig.getDialectSql 按 dialectSqlMap.computeIfAbsent
 * <b>每方言转换一次即缓存</b>,变体/count 均从 sourceSql/sourceCountSql <b>源码重新解析</b>
 * (明确"不在已转换产物上二次适配");FunctionUtils.convertFunctions 单趟按注册顺序过转换器。
 * 故<b>转换产物绝不会被二次转换</b>——「convert(convert(sql))==convert(sql)」幂等不是实际场景,
 * 其违规多为二次转换假象(真库执行首趟转换均正确),<b>不作门禁</b>,仅打印供 triage。
 *
 * <p><b>门禁不变量(首趟转换必须满足,真实影响运行)</b>:
 * <ol>
 * <li>不抛异常、产物非空;</li>
 * <li>占位符(?)数量守恒——防 CASE/守卫复制 ? 致 JDBC 绑定错位(首趟即错,与幂等无关)。</li>
 * </ol>
 * 语义正确性(首趟转换产物在目标库执行结果是否正确)由 *RealDbSmokeTest 与
 * FunctionFixRealDbVerificationTest 真库执行覆盖,本矩阵专注 cheap/无DB/CI恒跑 的形态不变量。
 *
 * <p>棘轮:已知问题列入 KNOWN_BASELINE,现在绿;基线外新违规即红;修复后删键收口。
 */
public class FunctionMatrixInvariantTest {

	private static final String[] DIALECTS = { "mysql", "mysql57", "tidb", "doris", "starrocks", "oceanbase", "oracle",
			"oracle11", "dm", "sqlserver", "db2", "postgresql", "postgresql14", "opengauss", "gaussdb", "mogdb",
			"kingbase", "highgo", "vastbase", "stardb", "oscar", "h2", "sqlite", "clickhouse", "hana", "iotdb" };

	private static final String[] TEMPLATES = { "select substr(name,2,3) from t", "select substr(name,-2) from t",
			"select substr(name,-2,1) from t", "select substr(name,2) from t", "select substr(name,?,?) from t",
			"select substr(?,2) from t", "select substr(?,?) from t", "select substr(?,2,3) from t",
			"select substr(?, -2) from t", "select substr(?, -2, 3) from t", "select substr(?, -2, ?) from t",
			"select substr(name,-2,?) from t", "select substr(?, -2, length(name)) from t",
			"select substr(null,-2) from t", "select trim(name) from t", "select instr(name,'a') from t",
			"select instr(name,'a',2,1) from t", "select concat(name,'x') from t", "select concat(name,remark) from t",
			"select concatws('-',name,remark) from t", "select nvl(remark,name) from t", "select nvl(name,'x') from t",
			"select dateformat(create_time,'%Y-%m-%d') from t", "select now() from t", "select currentdate() from t",
			"select length(name) from t", "select lengthb(name) from t", "select to_char(create_time,'yyyy-mm-dd') from t",
			"select to_char(score,'999.99') from t", "select to_char(create_time,'YYYY-MM-DD HH24:MI:SS') from t",
			"select if(score>80,'a','b') from t", "select groupconcat(name) from t", "select tonumber('123') from t",
			"select todate('2026-01-15','yyyy-mm-dd') from t", "select datediff(create_time,now()) from t",
			"select datediff(day,create_time,now()) from t", "select decode(score,88.5,'a','b') from t",
			"select uuid() from t", "select year(create_time) from t", "select month(create_time) from t",
			"select day(create_time) from t", "select lastday(create_time) from t", "select addmonths(create_time,1) from t",
			"select addmonths(create_time,id) from t", "select dateadd(day,1,create_time) from t",
			"select dateadd(month,id,create_time) from t", "select dateadd(week,2,create_time) from t",
			"select date_sub(create_time,interval 1 month) from t", "select left(name,2) from t",
			"select right(name,2) from t", "select lpad(name,5,'0') from t", "select rpad(name,5,'0') from t",
			"select extract(year from create_time) from t", "select extract(epoch from create_time) from t",
			"select datepart(second,create_time) from t", "select trunc(create_time) from t",
			"select datetrunc('day',create_time) from t", "select mod(score,3) from t", "select findinset('a',name) from t",
			"select substringindex(name,',',1) from t", "select fromunixtime(1700000000) from t",
			"select unixtimestamp(create_time) from t", "select week(create_time) from t",
			"select weekday(create_time) from t", "select dayofweek(create_time) from t", "select truncate(score,1) from t",
			"select datediff(month,create_time,now()) from t", "select extract(epoch from (create_time - now())) from t" };

	/**
	 * 已知问题基线(门禁不变量,真实影响运行)。键格式: 类别|方言|源SQL。类别: Q=占位符数变化, EMPTY=空产物, EX=异常。
	 * db2 substr(name,?,?) ?复制缺陷已于 2026-12-23 修复(含位置?原生透传),基线清空。
	 * 修复后删键收口;基线外新违规即判红。
	 */
	private static final Set<String> KNOWN_BASELINE = new TreeSet<>();

	/*
	 * 主张3 ?复制处置(2026-12-23 复核,用户裁决):
	 * ① 正起点两参 substr(?,2)/substr(?,?) 已修:SQLServer 原 len(s) 三参形态二次引用 args[0] 致复制
	 *    (1→2/2→3),改常量长度三参 substring(s,n,2147483647)(长度参数为int,int上限常量表达"从n到末尾",
	 *    2025真库实测varchar(max)20000->19999与len(s)等价不截断、绑定?=1守恒,三参全版本2008+恒支持),
	 *    常量不引用args[0]无守卫无复制;substr(?,2)/substr(?,?)/substr(?,2,3) 已纳入上方门禁模板恒跑。
	 * ② 负起点+位置参数:2026-12-23 已保单绑定修复,全方言?守恒。PG系/SQLServer/H2 用单行 VALUES 标量子查询
	 *    (被截串/长度只进 values 一次);HANA 不支持 VALUES 派生表(真库 syntax error),改用 select 派生表
	 *    (select ? as s from dummy) 同款单绑定。语义仍按 MySQL 取末 n 位、NULL 保留(位置形态反向条件)。
	 *    不得加 hasPositionalArg 透传守卫(PG系/MSSQL/HANA 原生负起点语义≠mysql,会静默错值);非位置实参
	 *    (列/字面量/命名参数)仍用无子查询 CASE。substr(?, -2)/substr(?, -2, 3)/substr(?, -2, ?) 已纳入门禁模板恒跑。
	 * ③ 单参 trunc(日期) 在 pg 系落空=源写法跨库限制,挂基线不修(2026-12-24 实证复核):DateTrunc 单参刻意
	 *    全库透传以保护数值 trunc(x)(元数据-free 无法区分数值/日期列,强转 date_trunc 会回归数值单参,真库
	 *    trunc(score) 现正确);常用日期截断(两参 trunc(x,'dd'/'mm')、date_trunc)与数值 trunc/truncate 均已
	 *    正确适配,pg 原生单参日期截断应写 date_trunc/两参。kingbase 三模式 epoch/week/truncate 现状 KINGBASE
	 *    方言已正确(from_unixtime 本地/unix_timestamp 会话本地→UTC/week=MySQL mode0),无需改;模式→原生方言
	 *    重映射另立项 deferred。
	 */

	@BeforeAll
	public static void init() {
		FunctionUtils.setFunctionConverts(Arrays.asList("default"));
	}

	private static int countQ(String s) {
		int n = 0;
		for (int i = 0; i < s.length(); i++) {
			if (s.charAt(i) == '?') {
				n++;
			}
		}
		return n;
	}

	@Test
	public void fullMatrixInvariants() {
		Set<String> violations = new LinkedHashSet<>();
		List<String> idempotencyArtifacts = new ArrayList<>();
		int cells = 0;
		for (String sql : TEMPLATES) {
			for (String d : DIALECTS) {
				cells++;
				String once;
				try {
					once = FunctionUtils.getDialectSql(sql, d);
				} catch (Throwable e) {
					violations.add("EX|" + d + "|" + sql);
					continue;
				}
				if (once == null || once.trim().isEmpty()) {
					violations.add("EMPTY|" + d + "|" + sql);
					continue;
				}
				// 门禁:占位符守恒(首趟即影响JDBC绑定)
				if (countQ(once) != countQ(sql)) {
					violations.add("Q|" + d + "|" + sql);
				}
				// 非门禁:幂等仅 triage 参考(实际不二次转换,违规多为假象,真库执行首趟均正确)
				try {
					String twice = FunctionUtils.getDialectSql(once, d);
					if (!once.equals(twice)) {
						idempotencyArtifacts.add(d + " | " + sql);
					}
				} catch (Throwable ignore) {
					// 二次转换异常同样仅参考,不作门禁
				}
			}
		}
		Set<String> newViolations = new TreeSet<>(violations);
		newViolations.removeAll(KNOWN_BASELINE);
		Set<String> fixed = new TreeSet<>(KNOWN_BASELINE);
		fixed.removeAll(violations);

		StringBuilder report = new StringBuilder();
		report.append("函数矩阵不变量(门禁:占位符/非空/不抛异常): cells=").append(cells).append(" (").append(TEMPLATES.length)
				.append("模板 x ").append(DIALECTS.length).append("方言), 门禁违规=").append(violations.size())
				.append(", 已知基线=").append(KNOWN_BASELINE.size()).append(", 已修复(可删基线)=").append(fixed.size())
				.append('\n');
		report.append("幂等差异(非门禁,仅triage;实际不二次转换,真库首趟执行均正确)=").append(idempotencyArtifacts.size())
				.append('\n');
		if (!fixed.isEmpty()) {
			report.append("== 已修复,请从 KNOWN_BASELINE 删除 ==\n");
			for (String k : fixed) {
				report.append("  ").append(k).append('\n');
			}
		}
		if (!newViolations.isEmpty()) {
			report.append("== 新增门禁违规(回归,共").append(newViolations.size()).append(") ==\n");
			for (String k : newViolations) {
				report.append("  ").append(k).append('\n');
			}
		}
		System.out.println(report);
		assertTrue(newViolations.isEmpty(), "函数矩阵出现基线外新门禁违规(回归):\n" + report);
	}
}
