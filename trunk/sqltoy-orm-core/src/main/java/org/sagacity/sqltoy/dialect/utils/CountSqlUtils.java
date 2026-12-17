package org.sagacity.sqltoy.dialect.utils;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.sagacity.sqltoy.config.SqlConfigParseUtils;
import org.sagacity.sqltoy.utils.SqlUtil;
import org.sagacity.sqltoy.utils.StringUtil;

/**
 * COUNT SQL 分支优化判定工具。
 * <p>
 * union-all-count 会把每个 UNION ALL 分支改写成单行 row_count 后求和。只有普通 SELECT 分支
 * 才能安全地截掉 SELECT 列表、直接按 FROM 计数；含分组、聚合、集合返回函数、行数限制等结构
 * 的分支必须整体包裹计数，否则会返回底层行数而非分支结果行数。
 * </p>
 */
public final class CountSqlUtils {

	private static final Pattern SELECT_KEYWORD_PATTERN = Pattern.compile("(?i)\\bselect\\b");
	private static final Pattern FROM_KEYWORD_PATTERN = Pattern.compile("(?i)\\bfrom\\b");
	private static final Pattern TOP_LEVEL_DISTINCT_PATTERN = Pattern.compile("(?i)\\b(distinct|distinctrow)\\b");
	private static final Pattern TOP_LEVEL_ROW_SHAPING_PATTERN = Pattern
			.compile("(?i)\\b(having|qualify|limit|offset|fetch|top)\\b");
	/**
	 * 顶层 SELECT 列表中的聚合函数(含 count):此类分支的行数不由 FROM 行数决定。
	 */
	private static final Pattern SELECT_AGGREGATE_PATTERN = Pattern.compile(
			"(?i)\\b(count|count_big|sum|avg|min|max|every|any|some|stddev|stddev_pop|stddev_samp|variance|var_pop|var_samp|"
					+ "array_agg|string_agg|listagg|group_concat|json_agg|jsonb_agg|json_arrayagg|json_objectagg|json_object_agg|xmlagg|"
					+ "bit_and|bit_or|bool_and|bool_or|collect|collect_list|collect_set|median|percentile_cont|percentile_disc|"
					+ "checksum_agg|approx_count_distinct|count_distinct|first|last|bit_xor|std|corr|covar_pop|covar_samp|"
					+ "grouping_id|wm_concat|jsonb_object_agg|range_agg|multirange_agg|uniq|uniqexact|argmin|argmax|"
					+ "grouparray|groupuniqarray|ndv|sumif|countif|avgif|minif|maxif|topk|quantile|quantiles|mode|"
					+ "bitmap_union|hll_union|regr_slope|regr_intercept)\\s*\\(");
	private static final Pattern SELECT_SET_RETURNING_PATTERN = Pattern.compile(
			"(?i)\\b(unnest|generate_series|generate_subscripts|explode|posexplode|json_table|openjson|regexp_split_to_table|string_split)\\s*\\(");

	private CountSqlUtils() {
	}

	/**
	 * 判断 union-all-count 的单个分支能否把 SELECT 列表截掉、直接按 FROM 计数。
	 * <p>
	 * 仅当分支是普通 SELECT、SELECT 列表不含聚合/集合返回函数、且顶层不存在 GROUP BY/HAVING/
	 * QUALIFY/LIMIT/OFFSET/FETCH/TOP/DISTINCT 时返回 true。子查询内的这些结构已通过括号深度和
	 * scalar subquery 掩码排除,避免把它们误判成外层分组/聚合而损失优化;不能确认时返回 false,
	 * 由调用方按整体包裹 count 处理,保证结果正确。
	 * </p>
	 */
	public static boolean isBranchCountOptimizable(String branch, boolean backslashEscape) {
		if (StringUtil.isBlank(branch)) {
			return false;
		}
		String trimmed = branch.trim().toLowerCase(Locale.ROOT);
		// 括号包裹的分支(常见于带 order by/limit 的 union 分支)、WITH 分支等不尝试截断
		if (!trimmed.startsWith("select")
				|| (trimmed.length() > 6 && Character.isLetterOrDigit(trimmed.charAt(6)))) {
			return false;
		}
		String masked = SqlConfigParseUtils.maskLiterals(branch, backslashEscape);
		// 去掉所有括号及括号内内容,再做顶层关键字判定:子查询/函数参数内的 group by、limit 等不参与
		String topLevel = maskTopLevelParenContent(masked);
		Matcher selectMatcher = SELECT_KEYWORD_PATTERN.matcher(topLevel);
		if (!selectMatcher.find()) {
			return false;
		}
		Matcher fromMatcher = FROM_KEYWORD_PATTERN.matcher(topLevel);
		if (!fromMatcher.find(selectMatcher.end())) {
			return false;
		}
		String topLevelSelect = topLevel.substring(selectMatcher.end(), fromMatcher.start());
		if (StringUtil.matches(topLevelSelect, TOP_LEVEL_DISTINCT_PATTERN)
				|| StringUtil.matches(topLevel, SqlUtil.GROUP_BY_PATTERN)
				|| StringUtil.matches(topLevel, TOP_LEVEL_ROW_SHAPING_PATTERN)) {
			return false;
		}
		// SELECT 列表:去掉标量子查询后再查聚合/集合返回函数,保留函数嵌套参数(如 coalesce(sum(x),0))
		String selectFields = maskScalarSubqueries(masked.substring(selectMatcher.end(), fromMatcher.start()));
		return !StringUtil.matches(selectFields, SELECT_AGGREGATE_PATTERN)
				&& !StringUtil.matches(selectFields, SELECT_SET_RETURNING_PATTERN);
	}

	/**
	 * 将括号内内容替换为等长空格(括号本身也替换):用于只识别顶层 SQL 关键字。
	 */
	private static String maskTopLevelParenContent(String maskedSql) {
		StringBuilder result = new StringBuilder(maskedSql);
		int depth = 0;
		for (int i = 0, n = maskedSql.length(); i < n; i++) {
			char ch = maskedSql.charAt(i);
			if (ch == '(') {
				depth++;
				result.setCharAt(i, ' ');
			} else if (ch == ')') {
				if (depth > 0) {
					depth--;
				}
				result.setCharAt(i, ' ');
			} else if (depth > 0) {
				result.setCharAt(i, ' ');
			}
		}
		return result.toString();
	}

	/**
	 * 将 SELECT 列表中的标量子查询(以 select/with 开头的括号片段)替换为等长空格,
	 * 但保留普通函数嵌套参数,供聚合函数判定。
	 */
	private static String maskScalarSubqueries(String selectFields) {
		char[] chars = selectFields.toCharArray();
		int i = 0;
		while (i < chars.length) {
			if (chars[i] != '(') {
				i++;
				continue;
			}
			int start = i;
			int j = i + 1;
			while (j < chars.length && Character.isWhitespace(chars[j])) {
				j++;
			}
			if (!startsWithKeyword(chars, j, "select") && !startsWithKeyword(chars, j, "with")) {
				i++;
				continue;
			}
			int depth = 0;
			int end = start;
			while (end < chars.length) {
				if (chars[end] == '(') {
					depth++;
				} else if (chars[end] == ')') {
					depth--;
					if (depth == 0) {
						end++;
						break;
					}
				}
				end++;
			}
			for (int k = start; k < end; k++) {
				chars[k] = ' ';
			}
			i = end;
		}
		return new String(chars);
	}

	private static boolean startsWithKeyword(char[] chars, int start, String keyword) {
		int length = keyword.length();
		if (start < 0 || start + length > chars.length) {
			return false;
		}
		for (int i = 0; i < length; i++) {
			if (Character.toLowerCase(chars[start + i]) != keyword.charAt(i)) {
				return false;
			}
		}
		int next = start + length;
		return next >= chars.length || (!Character.isLetterOrDigit(chars[next]) && chars[next] != '_');
	}
}
