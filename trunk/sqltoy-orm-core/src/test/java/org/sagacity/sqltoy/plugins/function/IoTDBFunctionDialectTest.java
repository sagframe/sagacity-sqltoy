package org.sagacity.sqltoy.plugins.function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Apache IoTDB 2.0 表模型默认函数转换契约。
 *
 * <p>
 * 首轮只锁定两类内容：IoTDB 原生已有明确等价物的函数，以及已有通用改写/IoTDB
 * 原生写法已经可用的函数。未纳入首轮的复杂函数不在此处伪装成已支持。
 * </p>
 */
public class IoTDBFunctionDialectTest {

	@BeforeAll
	public static void init() {
		FunctionUtils.setFunctionConverts(Arrays.asList("default"));
	}

	private static String convert(String sql) {
		return FunctionUtils.getDialectSql(sql, "iotdb");
	}

	@Test
	public void instrFamilyUsesNativeStrposForTwoArgumentsOnly() {
		String expected = "select strpos(name,'a') from t";
		// STRPOS 是 IoTDB 原生函数，不能被通用规则破坏成 INSTR
		assertEquals(expected, convert("select strpos(name,'a') from t"), "原生 strpos 应保持可用");
		assertEquals(expected, convert("select posstr(name,'a') from t"), "haystack-first 的 posstr 应转 strpos");
		assertEquals(expected, convert("select instr(name,'a') from t"), "haystack-first 的 instr 应转 strpos");
		assertEquals(expected, convert("select locate('a',name) from t"), "needle-first 的 locate 应转 strpos");
		assertEquals(expected, convert("select charindex('a',name) from t"), "needle-first 的 charindex 应转 strpos");
		assertEquals(expected, convert("select position('a' in name) from t"), "needle-first 的 position 应转 strpos");
		String instr4 = "select instr(name,'a',1,2) from t";
		assertEquals(instr4, convert(instr4), "3/4 参起始位与 occurrence 语义本轮不转换");
		String locate3 = "select locate('a',name,2) from t";
		assertEquals(locate3, convert(locate3), "3 参 locate 起始位本轮不转换");
	}

	@Test
	public void substrFamilyMapsToSubstringForNonNegativeStart() {
		assertEquals("select substring(name,1,3) from t", convert("select substr(name,1,3) from t"));
		assertEquals("select substring(name,1,3) from t", convert("select substring(name,1,3) from t"));
		assertEquals("select substring(name,1,3) from t", convert("select mid(name,1,3) from t"));
		assertEquals("select substring(name,2) from t", convert("select substr(name,2) from t"));
		assertEquals("select substring(name,1,3) from t", convert("select substr(name,0,3) from t"),
				"起点0按既有契约归一为1");
		String negative = "select substr(name,-2) from t";
		assertEquals(negative, convert(negative), "负起点语义与 IoTDB 原生 substring 不同，本轮不得静默改名");
	}

	@Test
	public void lengthFamilyMapsToNativeLength() {
		assertEquals("select length(name) from t", convert("select length(name) from t"));
		assertEquals("select length(name) from t", convert("select char_length(name) from t"));
		assertEquals("select length(name) from t", convert("select character_length(name) from t"));
		assertEquals("select length(name) from t", convert("select len(name) from t"));
		// 字节长度语义与 IoTDB LENGTH 不同，本轮不映射
		assertEquals("select lengthb(name) from t", convert("select lengthb(name) from t"));
		assertEquals("select datalength(name) from t", convert("select datalength(name) from t"));
	}

	@Test
	public void nowFamilyMapsToNativeNow() {
		String expected = "select now() from t";
		assertEquals(expected, convert("select now() from t"));
		assertEquals(expected, convert("select sysdate from t"));
		assertEquals(expected, convert("select getdate() from t"));
		assertEquals(expected, convert("select current_timestamp from t"));
		assertEquals(expected, convert("select systimestamp from t"));
	}

	@Test
	public void nvlFamilyUsesCoalesceOrCase() {
		assertEquals("select coalesce(name,'x') from t", convert("select nvl(name,'x') from t"));
		assertEquals("select coalesce(name,'x') from t", convert("select ifnull(name,'x') from t"));
		assertEquals("select case when name is not null then 'y' else 'n' end from t",
				convert("select nvl2(name,'y','n') from t"));
		assertEquals("select case when name is null then 1 else 0 end from t", convert("select isnull(name) from t"));
	}

	@Test
	public void alreadyWorkingNativeAndGenericConversionsStayLocked() {
		assertEquals("select trim(name) from t", convert("select trim(name) from t"));
		assertEquals("select concat(name,'-','x') from t", convert("select concat(name,'-','x') from t"));
		assertEquals("select extract(year from ts) from t", convert("select extract(year from ts) from t"));
		assertEquals("select EXTRACT(YEAR FROM ts), EXTRACT(MONTH FROM ts), EXTRACT(DAY FROM ts) from t",
				convert("select year(ts), month(ts), day(ts) from t"));
		assertEquals("select  case when score>1 then 'a' else 'b' end  from t",
				convert("select if(score>1,'a','b') from t"));
		assertEquals("select (case  when score=1 then 'a' else 'b' end) from t",
				convert("select decode(score,1,'a','b') from t"));
	}

	@Test
	public void modUsesPercentOperator() {
		assertEquals("select ((score) % (2)) from t", convert("select mod(score,2) from t"));
		assertEquals("select ((5) % (3)) from t", convert("select mod(5,3) from t"));
	}

	@Test
	public void leftRightUseSubstringAndLength() {
		assertEquals("select substring(name,1,2) from t", convert("select left(name,2) from t"));
		assertEquals("select substring(name,length(name)-2+1,2) from t",
				convert("select right(name,2) from t"));
		assertEquals("select substring(name,1,0) from t", convert("select left(name,0) from t"));
		assertEquals("select substring(name,1,0) from t", convert("select right(name,-1) from t"));
		// right 的 source 和 count 都会被引用两次;位置占位符复制会错位,必须 IGNORE。
		String rightSourceParam = "select right(?,2) from t";
		assertEquals(rightSourceParam, convert(rightSourceParam));
		String rightCountParam = "select right(name,?) from t";
		assertEquals(rightCountParam, convert(rightCountParam));
		assertEquals("select substring(?,1,2) from t", convert("select left(?,2) from t"));
	}

	@Test
	public void toNumberUsesDoubleCastForSingleArgument() {
		assertEquals("select CAST(score AS DOUBLE) from t", convert("select to_number(score) from t"));
		String formatted = "select to_number(name,'999.99') from t";
		assertEquals(formatted, convert(formatted), "带格式模型形态不转换");
	}

	@Test
	public void unixTimestampUsesEpochMillisMath() {
		assertEquals("select CAST(CAST(ts AS TIMESTAMP) AS INT64)/1000 from t",
				convert("select unix_timestamp(ts) from t"));
		assertEquals("select CAST(NOW() AS INT64)/1000 from t", convert("select unix_timestamp() from t"));
	}

	@Test
	public void fromUnixTimeUsesTimestampCast() {
		assertEquals("select CAST(CAST(1767225600 AS DOUBLE)*1000 AS TIMESTAMP)",
				convert("select from_unixtime(1767225600)"));
		assertEquals("select CAST(CAST(ts AS DOUBLE)*1000 AS TIMESTAMP) from t",
				convert("select from_unixtime(ts) from t"));
		assertEquals("select CAST(CAST(1767225600 AS DOUBLE)*1000 AS TIMESTAMP)",
				convert("select to_timestamp(1767225600)"));
		String formatted = "select from_unixtime(1767225600,'%Y-%m-%d')";
		assertEquals(formatted, convert(formatted), "带格式参数形态不转换");
	}

	@Test
	public void dateTruncUsesDateBinWithExplicitOrigin() {
		assertEquals("select date_bin(1mo,CAST(ts AS TIMESTAMP),1970-01-01T00:00:00.000) from t",
				convert("select date_trunc('month',ts) from t"));
		assertEquals("select date_bin(1mo,CAST(ts AS TIMESTAMP),1970-01-01T00:00:00.000) from t",
				convert("select trunc(ts,'MM') from t"));
		assertEquals("select date_bin(1d,CAST(ts AS TIMESTAMP),1970-01-01T00:00:00.000) from t",
				convert("select date_trunc('day',ts) from t"));
		assertEquals("select date_bin(1week,CAST(ts AS TIMESTAMP),1969-12-29T00:00:00.000) from t",
				convert("select date_trunc('week',ts) from t"));
		assertEquals("select date_bin(3mo,CAST(ts AS TIMESTAMP),1970-01-01T00:00:00.000) from t",
				convert("select date_trunc('quarter',ts) from t"));
		assertEquals("select date_bin(1y,CAST(ts AS TIMESTAMP),1970-01-01T00:00:00.000) from t",
				convert("select date_trunc('year',ts) from t"));
	}

	@Test
	public void currentDateUsesDateBinOfNow() {
		for (String source : new String[] { "select curdate() from t", "select current_date from t",
				"select current_date() from t" }) {
			String converted = convert(source);
			assertTrue(converted.contains("date_bin(1d,CAST(now() AS TIMESTAMP),1970-01-01T00:00:00.000)"),
					source + " => " + converted);
			assertTrue(converted.contains("AS DATE"), source + " => " + converted);
			assertFalse(converted.toLowerCase(java.util.Locale.ROOT).contains("curdate")
					|| converted.toLowerCase(java.util.Locale.ROOT).contains("current_date"),
					source + " => " + converted);
		}
	}

	@Test
	public void findInSetUsesStrposAndIotdbStringFunctions() {
		String projection = convert("select find_in_set('vip',tags) from t");
		assertFalse(projection.contains("find_in_set"), projection);
		assertTrue(projection.contains("strpos("), projection);
		assertTrue(projection.contains("substring("), projection);
		assertFalse(projection.contains("instr("), projection);
		assertFalse(projection.contains("substr("), projection);
		String predicate = convert("select count(1) from t where find_in_set('vip',tags)>0");
		assertFalse(predicate.contains("find_in_set"), predicate);
		assertTrue(predicate.contains("strpos("), predicate);
	}

	@Test
	public void concatWsUsesIotdbConcatSemantics() {
		String converted = convert("select concat_ws('-',name,remark) from t");
		assertFalse(converted.contains("concat_ws"), converted);
		assertTrue(converted.contains("coalesce(name,'')"), converted);
		assertTrue(converted.contains("case when remark is null then ''"), converted);
		assertTrue(converted.contains("'-'||remark"), converted);
		String dynamicSeparator = convert("select concat_ws(sep,name,remark) from t");
		assertTrue(dynamicSeparator.contains("CAST(NULL AS STRING)"), dynamicSeparator);
	}

	@Test
	public void dateFormatAndToCharUseIotdbFormat() {
		assertEquals("select format('%1$tY-%1$tm-%1$td',CAST(ts AS TIMESTAMP)) from t",
				convert("select date_format(ts,'%Y-%m-%d') from t"));
		assertEquals("select format('%1$tY-%1$tm-%1$td %1$tH:%1$tM:%1$tS',CAST(ts AS TIMESTAMP)) from t",
				convert("select date_format(ts,'yyyy-MM-dd HH:mm:ss') from t"));
		assertEquals("select format('%1$tY-%1$tm-%1$td %1$tH:%1$tM:%1$tS',CAST(ts AS TIMESTAMP)) from t",
				convert("select to_char(ts,'YYYY-MM-DD HH24:MI:SS') from t"));
		assertEquals("select format('%1$tY-%1$tm-%1$td',CAST(ts AS TIMESTAMP)) from t",
				convert("select to_char(ts,'yyyy-MM-dd') from t"));
		String numeric = "select to_char(score,'999.99') from t";
		assertEquals(numeric, convert(numeric), "数值格式模型不在本轮范围");
	}

	@Test
	public void weekdayAndDayofweekUseExtractDowWhileWeekStaysUnchanged() {
		assertEquals("select EXTRACT(DOW FROM CAST(ts AS TIMESTAMP)) - 1 from t",
				convert("select weekday(ts) from t"));
		assertEquals("select (EXTRACT(DOW FROM CAST(ts AS TIMESTAMP)) % 7) + 1 from t",
				convert("select dayofweek(ts) from t"));
		String week = "select week(ts) from t";
		assertEquals(week, convert(week), "week() 语义不等价，本轮不转换");
	}

	@Test
	public void toDateOnlyAdaptsUnformattedSingleArgument() {
		assertEquals("select CAST('2026-01-02' AS TIMESTAMP)", convert("select to_date('2026-01-02')"));
		assertEquals("select CAST(ts AS TIMESTAMP) from t", convert("select to_date(ts) from t"));
		String withFormat = "select to_date('2026-01-02','yyyy-MM-dd')";
		assertEquals(withFormat, convert(withFormat), "带格式模型没有原生解析函数,返回 IGNORE");
		String strToDate = "select str_to_date('2026-01-02','%Y-%m-%d')";
		assertEquals(strToDate, convert(strToDate), "带格式模型返回 IGNORE");
	}

	@Test
	public void dateDiffAdaptsArithmeticCapableUnitsOnly() {
		String twoArgs = convert("select datediff(ts1,ts2) from t");
		assertFalse(twoArgs.contains("datediff"), twoArgs);
		assertFalse(twoArgs.contains("date_bin"), twoArgs);
		assertTrue(twoArgs.contains("CAST(CAST(CAST(CAST(ts1 AS TIMESTAMP) AS DATE) AS TIMESTAMP) AS INT64)"), twoArgs);
		assertTrue(twoArgs.contains("CAST(CAST(CAST(CAST(ts2 AS TIMESTAMP) AS DATE) AS TIMESTAMP) AS INT64)"), twoArgs);
		assertTrue(twoArgs.contains("ROUND(") && twoArgs.contains("/86400000.0"), twoArgs);
		String day = convert("select datediff(day,ts1,ts2) from t");
		assertFalse(day.contains("datediff"), day);
		assertTrue(day.startsWith("select -("), day);
		String hour = convert("select timestampdiff(hour,ts1,ts2) from t");
		assertFalse(hour.contains("timestampdiff"), hour);
		assertTrue(hour.contains(")/3600000"), hour);
		String week = convert("select datediff(week,ts1,ts2) from t");
		assertTrue(week.contains(")/7 AS INT32"), week);
		String month = convert("select datediff(month,ts1,ts2) from t");
		assertFalse(month.contains("datediff"), month);
		assertTrue(month.contains("EXTRACT(YEAR FROM CAST(ts2 AS TIMESTAMP))"), month);
		assertTrue(month.contains("EXTRACT(MONTH FROM CAST(ts1 AS TIMESTAMP))"), month);
		String year = convert("select datediff(year,ts1,ts2) from t");
		assertFalse(year.contains("datediff"), year);
		assertTrue(year.contains("EXTRACT(YEAR FROM CAST(ts2 AS TIMESTAMP))"), year);
		String unsupported = "select datediff(quarter,ts1,ts2) from t";
		assertEquals(unsupported, convert(unsupported), "不支持的单位返回 IGNORE");
	}

	@Test
	public void dateAddAdaptsFixedDurationUnitsAndIgnoresCalendarMonths() {
		assertEquals(
				"select CAST(CAST(CAST(ts AS TIMESTAMP) AS INT64)+(1)*86400000 AS TIMESTAMP) from t",
				convert("select dateadd(day,1,ts) from t"));
		assertEquals(
				"select CAST(CAST(CAST(ts AS TIMESTAMP) AS INT64)+(-1)*3600000 AS TIMESTAMP) from t",
				convert("select date_sub(ts, interval 1 hour) from t"));
		assertEquals(
				"select CAST(CAST(CAST(ts AS TIMESTAMP) AS INT64)+(2)*604800000 AS TIMESTAMP) from t",
				convert("select date_add(ts, interval 2 week) from t"));
		String month = "select date_add(ts, interval 1 month) from t";
		assertEquals(month, convert(month), "月份无简单日历运算,返回 IGNORE");
		String year = "select dateadd(year,1,ts) from t";
		assertEquals(year, convert(year), "年份无简单日历运算,返回 IGNORE");
	}

	@Test
	public void truncateAdaptsOnlyNonNegativeIntegerLiteralScale() {
		assertEquals("select SIGN(score)*FLOOR(ABS(score)*100.0)/100.0 from t",
				convert("select truncate(score,2) from t"));
		assertEquals("select SIGN(score)*FLOOR(ABS(score)*100.0)/100.0 from t",
				convert("select trunc(score,'2') from t"));
		assertEquals("select SIGN(score)*FLOOR(ABS(score)*1.0)/1.0 from t",
				convert("select truncate(score,0) from t"));
		String expressionScale = "select truncate(score,1+1) from t";
		assertEquals(expressionScale, convert(expressionScale), "动态位数返回 IGNORE");
		String negativeScale = "select truncate(score,-1) from t";
		assertEquals(negativeScale, convert(negativeScale), "负位数返回 IGNORE");
		String overflowTenDigits = "select truncate(score,'9999999999') from t";
		assertEquals(overflowTenDigits, convert(overflowTenDigits), "超 int 范围位数不得抛 NumberFormatException");
		String oversizeNineDigits = "select truncate(score,999999999) from t";
		assertEquals(oversizeNineDigits, convert(oversizeNineDigits), "解析安全但超出允许位数应 IGNORE");
	}

	@Test
	public void lastDayUsesCalendarMonthRuleConstruction() {
		String converted = convert("select last_day(ts) from t");
		assertFalse(converted.contains("last_day"), converted);
		assertFalse(converted.contains("date_bin"), converted);
		assertTrue(converted.contains("substring(format('%1$tY-%1$tm-01',CAST(ts AS TIMESTAMP)),1,8)"), converted);
		assertTrue(converted.contains("EXTRACT(MONTH FROM CAST(ts AS TIMESTAMP)) in (4,6,9,11)"), converted);
		assertTrue(converted.contains("% 400=0"), converted);
		String positional = "select last_day(?) from t";
		assertEquals(positional, convert(positional), "月末表达式会重复引用入参,位置占位符返回 IGNORE");
	}

	@Test
	public void substringIndexStaysIgnored() {
		String sql = "select substring_index(name,',',2) from t";
		assertEquals(sql, convert(sql), "SubstringIndex 继续返回 IGNORE");
	}
}
