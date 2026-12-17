package org.sagacity.sqltoy.plugins.formater.impl;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.sagacity.sqltoy.config.SqlConfigParseUtils;
import org.sagacity.sqltoy.plugins.formater.SqlHighlighter;

/**
 * @project sagacity-sqltoy
 * @description 控制台 ANSI 方言感知 SQL 语法高亮(关键字/字符串/数字/注释)
 * @author 李小平
 * @version v1.0,Date:2026-12-04
 */
public class AnsiSqlHighlighter implements SqlHighlighter {

	private static final String RESET = "\u001B[0m";
	private static final String KEYWORD = "\u001B[36m";
	private static final String STRING = "\u001B[32m";
	private static final String NUMBER = "\u001B[33m";
	private static final String COMMENT = "\u001B[90m";

	private static final String FAMILY_GENERIC = "generic";
	private static final String FAMILY_MYSQL = "mysql";
	private static final String FAMILY_ORACLE = "oracle";
	private static final String FAMILY_PG = "pg";
	private static final String FAMILY_SQLSERVER = "sqlserver";
	private static final String FAMILY_CLICKHOUSE = "clickhouse";

	private static final Set<String> COMMON_KEYWORDS = unmodifiable(new HashSet<>(Arrays.asList(
			"select", "from", "where", "and", "or", "not", "in", "exists", "between", "like", "ilike", "is", "null",
			"as", "on", "join", "inner", "left", "right", "full", "outer", "cross", "union", "all", "distinct", "group",
			"by", "having", "order", "asc", "desc", "limit", "offset", "fetch", "next", "only", "insert", "into",
			"values", "update", "set", "delete", "create", "alter", "drop", "table", "view", "index", "primary", "key",
			"foreign", "references", "constraint", "default", "case", "when", "then", "else", "end", "with", "recursive",
			"over", "partition", "rows", "range", "unbounded", "preceding", "following", "current", "row", "cast",
			"coalesce", "nullif", "count", "sum", "avg", "min", "max", "true", "false", "asc", "desc", "unique", "check",
			"using", "intersect", "except", "minus", "merge", "matched", "matching", "when", "dual", "some", "any",
			"escape", "natural", "lateral", "window", "filter", "within", "group", "rollup", "cube", "grouping", "sets",
			"for", "of", "share", "update", "returning", "into", "declare", "begin", "commit", "rollback", "savepoint",
			"transaction", "truncate", "replace", "ignore", "conflict", "do", "nothing", "call", "execute", "procedure",
			"function", "trigger", "if", "elsif", "elseif", "loop", "while", "return", "returns", "grant", "revoke",
			"to", "user", "role", "schema", "database", "column", "add", "modify", "rename", "comment", "analyze",
			"explain", "describe", "show", "use", "start", "work", "isolation", "level", "read", "write", "committed",
			"uncommitted", "repeatable", "serializable", "no", "wait", "nowait", "skip", "locked")));

	private static final Set<String> MYSQL_EXTRA = unmodifiable(new HashSet<>(Arrays.asList("straight_join",
			"force", "index", "use", "ignore", "key", "low_priority", "high_priority", "delayed", "quick", "sql_cache",
			"sql_no_cache", "sql_calc_found_rows", "dual", "regexp", "rlike", "xor", "div", "mod", "interval", "day",
			"hour", "minute", "second", "year", "month", "week", "microsecond", "unsigned", "zerofill", "auto_increment",
			"engine", "charset", "collate", "character", "binary", "blob", "text", "tinyint", "mediumint", "bigint",
			"datetime", "timestamp", "enum", "set", "json", "generated", "always", "stored", "virtual", "duplicate",
			"separator", "outfile", "infile", "load", "data", "local", "lock", "tables", "unlock", "flush")));

	private static final Set<String> ORACLE_EXTRA = unmodifiable(new HashSet<>(Arrays.asList("rownum", "rowid",
			"sysdate", "systimestamp", "nvl", "nvl2", "decode", "connect", "prior", "start", "nocycle", "siblings",
			"pivot", "unpivot", "model", "dimension", "measures", "rules", "upsert", "purge", "flashback", "versions",
			"scn", "timestamp", "sample", "block", "seed", "minus", "intersect", "returning", "bulk", "collect", "forall",
			"exception", "pragma", "autonomous_transaction", "package", "body", "type", "varchar2", "nvarchar2",
			"number", "pls_integer", "binary_integer", "clob", "blob", "bfile", "raw", "long", "date", "interval", "year",
			"month", "day", "second", "to", "from", "timezone", "sessiontimezone", "dbtimezone", "dual")));

	private static final Set<String> PG_EXTRA = unmodifiable(new HashSet<>(Arrays.asList("returning", "ilike",
			"similar", "array", "unnest", "lateral", "only", "tablesample", "bernoulli", "system", "repeatable",
			"materialized", "concurrently", "vacuum", "analyze", "cluster", "reindex", "listen", "notify", "unlisten",
			"copy", "stdin", "stdout", "delimiter", "csv", "header", "quote", "escape", "null", "force", "not", "null",
			"jsonb", "json", "uuid", "boolean", "true", "false", "serial", "bigserial", "smallserial", "text", "bytea",
			"inet", "cidr", "macaddr", "tsvector", "tsquery", "limit", "offset", "fetch", "first", "next", "rows",
			"only", "with", "ties", "conflicts", "excluded", "on", "conflict", "do", "update", "nothing", "returning")));

	private static final Set<String> SQLSERVER_EXTRA = unmodifiable(new HashSet<>(Arrays.asList("top", "nolock",
			"rowlock", "paglock", "tablock", "updlock", "holdlock", "xlock", "readpast", "nowait", "output", "inserted",
			"deleted", "identity", "identity_insert", "getdate", "getutcdate", "datediff", "dateadd", "isnull", "iif",
			"pivot", "unpivot", "cross", "apply", "outer", "apply", "option", "recompile", "force", "order", "offset",
			"fetch", "next", "rows", "only", "percent", "ties", "merge", "using", "matched", "not", "by", "source",
			"target", "output", "into", "declare", "begin", "try", "catch", "throw", "raiserror", "goto", "waitfor",
			"delay", "time", "nvarchar", "varchar", "nchar", "char", "datetime2", "datetimeoffset", "uniqueidentifier",
			"varbinary", "image", "xml", "hierarchyid", "geography", "geometry")));

	private static final Set<String> CLICKHOUSE_EXTRA = unmodifiable(new HashSet<>(Arrays.asList("prewhere", "sample",
			"format", "settings", "global", "array", "join", "any", "all", "asof", "semi", "anti", "final", "engine",
			"partition", "by", "order", "primary", "key", "ttl", "materialized", "view", "dictionary", "remote",
			"cluster", "sharding", "key", "replica", "zookeeper", "merge", "tree", "replacing", "collapsing",
			"summing", "aggregating", "buffer", "distributed", "memory", "log", "tinylog", "stripe", "log")));

	private static final Map<String, Set<String>> KEYWORD_BY_FAMILY = buildKeywordMap();

	private static Map<String, Set<String>> buildKeywordMap() {
		// jre8同步适配:Map.of(JDK9)改HashMap填充
		Map<String, Set<String>> map = new HashMap<>();
		map.put(FAMILY_GENERIC, COMMON_KEYWORDS);
		map.put(FAMILY_MYSQL, merge(MYSQL_EXTRA));
		map.put(FAMILY_ORACLE, merge(ORACLE_EXTRA));
		map.put(FAMILY_PG, merge(PG_EXTRA));
		map.put(FAMILY_SQLSERVER, merge(SQLSERVER_EXTRA));
		map.put(FAMILY_CLICKHOUSE, merge(CLICKHOUSE_EXTRA));
		return map;
	}

	private static Set<String> merge(Set<String> extra) {
		Set<String> set = new HashSet<>(AnsiSqlHighlighter.COMMON_KEYWORDS);
		set.addAll(extra);
		return Collections.unmodifiableSet(set);
	}

	private static Set<String> unmodifiable(Set<String> set) {
		return Collections.unmodifiableSet(set);
	}

	@Override
	public String highlight(String sql, String dialect) {
		if (sql == null || sql.isEmpty()) {
			return sql;
		}
		// NO_COLOR 约定:存在该环境变量则关闭着色
		if (System.getenv("NO_COLOR") != null) {
			return sql;
		}
		Set<String> keywords = KEYWORD_BY_FAMILY.get(resolveFamily(dialect));
		if (keywords == null) {
			keywords = COMMON_KEYWORDS;
		}
		// 与SQL解析同口径:仅mysql系反斜杠转义,否则标准SQL的 'C:\' 会把后续整段吞进字符串色
		boolean backslashEscape = SqlConfigParseUtils.isBackslashEscape(dialect);
		StringBuilder out = new StringBuilder(sql.length() + 64);
		int len = sql.length();
		int i = 0;
		while (i < len) {
			char c = sql.charAt(i);
			// 行注释 --
			if (c == '-' && i + 1 < len && sql.charAt(i + 1) == '-') {
				int end = indexOfLineEnd(sql, i + 2);
				appendColored(out, COMMENT, sql.substring(i, end));
				i = end;
				continue;
			}
			// 块注释 /* */
			if (c == '/' && i + 1 < len && sql.charAt(i + 1) == '*') {
				int end = sql.indexOf("*/", i + 2);
				if (end < 0) {
					appendColored(out, COMMENT, sql.substring(i));
					break;
				}
				end += 2;
				appendColored(out, COMMENT, sql.substring(i, end));
				i = end;
				continue;
			}
			// 字符串字面量
			if (c == '\'') {
				int end = scanQuoted(sql, i, '\'', backslashEscape);
				appendColored(out, STRING, sql.substring(i, end));
				i = end;
				continue;
			}
			// 双引号 / 反引号 / 方括号标识符:保持原样(避免误着色)
			if (c == '"' || c == '`') {
				int end = scanQuoted(sql, i, c, false);
				out.append(sql, i, end);
				i = end;
				continue;
			}
			if (c == '[') {
				int end = sql.indexOf(']', i + 1);
				if (end < 0) {
					out.append(sql.substring(i));
					break;
				}
				out.append(sql, i, end + 1);
				i = end + 1;
				continue;
			}
			// 数字
			if (isDigit(c) || (c == '.' && i + 1 < len && isDigit(sql.charAt(i + 1)))) {
				int end = scanNumber(sql, i);
				appendColored(out, NUMBER, sql.substring(i, end));
				i = end;
				continue;
			}
			// 标识符 / 关键字
			if (isIdentStart(c)) {
				int end = i + 1;
				while (end < len && isIdentPart(sql.charAt(end))) {
					end++;
				}
				String word = sql.substring(i, end);
				if (keywords.contains(word.toLowerCase(Locale.ROOT))) {
					appendColored(out, KEYWORD, word);
				} else {
					out.append(word);
				}
				i = end;
				continue;
			}
			out.append(c);
			i++;
		}
		return out.toString();
	}

	static String resolveFamily(String dialect) {
		if (dialect == null || dialect.isEmpty()) {
			return FAMILY_GENERIC;
		}
		String d = dialect.toLowerCase(Locale.ROOT).trim();
		if (d.contains("mysql") || d.equals("mariadb") || d.equals("tidb") || d.equals("innosql") || d.equals("h2")
				|| d.equals("doris") || d.equals("starrocks") || d.equals("sqlite") || d.equals("tdengine")
				|| d.equals("impala")) {
			return FAMILY_MYSQL;
		}
		if (d.contains("oracle") || d.equals("dm") || d.equals("oscar") || d.equals("oceanbase")) {
			return FAMILY_ORACLE;
		}
		if (d.contains("postgres") || d.equals("greenplum") || d.equals("gaussdb") || d.equals("kingbase")
				|| d.equals("mogdb") || d.equals("vastbase") || d.equals("opengauss") || d.equals("stardb")
				|| d.equals("highgo") || d.equals("hana")) {
			return FAMILY_PG;
		}
		if (d.contains("sqlserver") || d.equals("mssql")) {
			return FAMILY_SQLSERVER;
		}
		if (d.contains("clickhouse")) {
			return FAMILY_CLICKHOUSE;
		}
		return FAMILY_GENERIC;
	}

	private static void appendColored(StringBuilder out, String color, String text) {
		out.append(color).append(text).append(RESET);
	}

	private static int indexOfLineEnd(String sql, int from) {
		int len = sql.length();
		for (int i = from; i < len; i++) {
			char c = sql.charAt(i);
			if (c == '\n' || c == '\r') {
				return i;
			}
		}
		return len;
	}

	/**
	 * 扫描引号串;escapeBackslash=true 时识别 \' (mysql 风格)
	 */
	private static int scanQuoted(String sql, int start, char quote, boolean escapeBackslash) {
		int len = sql.length();
		int i = start + 1;
		while (i < len) {
			char c = sql.charAt(i);
			if (escapeBackslash && c == '\\' && i + 1 < len) {
				i += 2;
				continue;
			}
			if (c == quote) {
				// '' 转义
				if (i + 1 < len && sql.charAt(i + 1) == quote) {
					i += 2;
					continue;
				}
				return i + 1;
			}
			i++;
		}
		return len;
	}

	private static int scanNumber(String sql, int start) {
		int len = sql.length();
		int i = start;
		boolean seenDot = false;
		boolean seenExp = false;
		while (i < len) {
			char c = sql.charAt(i);
			if (isDigit(c)) {
				i++;
				continue;
			}
			if (c == '.' && !seenDot && !seenExp) {
				seenDot = true;
				i++;
				continue;
			}
			if ((c == 'e' || c == 'E') && !seenExp && i + 1 < len) {
				char n = sql.charAt(i + 1);
				if (isDigit(n) || ((n == '+' || n == '-') && i + 2 < len && isDigit(sql.charAt(i + 2)))) {
					seenExp = true;
					i += (n == '+' || n == '-') ? 2 : 1;
					continue;
				}
			}
			break;
		}
		return i;
	}

	private static boolean isDigit(char c) {
		return c >= '0' && c <= '9';
	}

	private static boolean isIdentStart(char c) {
		return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || c == '_' || c == '#';
	}

	private static boolean isIdentPart(char c) {
		return isIdentStart(c) || isDigit(c) || c == '$';
	}
}
