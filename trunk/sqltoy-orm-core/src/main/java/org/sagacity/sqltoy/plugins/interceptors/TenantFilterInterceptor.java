package org.sagacity.sqltoy.plugins.interceptors;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.sagacity.sqltoy.SqlToyConstants;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.config.SqlConfigParseUtils;
import org.sagacity.sqltoy.config.model.EntityMeta;
import org.sagacity.sqltoy.config.model.OperateType;
import org.sagacity.sqltoy.config.model.SqlToyConfig;
import org.sagacity.sqltoy.config.model.SqlToyResult;
import org.sagacity.sqltoy.plugins.SqlInterceptor;
import org.sagacity.sqltoy.utils.ReservedWordsUtil;
import org.sagacity.sqltoy.utils.SqlUtil;
import org.sagacity.sqltoy.utils.StringUtil;

/**
 * @project sagacity-sqltoy
 * @description 提供授权租户数据权限过滤
 * @author zhongxuchen
 * @version v1.0,Date:2022-09-21
 * @modify Date:2022-09-21,修改说明
 */
public class TenantFilterInterceptor implements SqlInterceptor {

	// update 2026-11-12 分页尾缀定位:无where的实体分页SQL已带limit/offset/fetch尾缀,
	// 租户条件必须插在其前(原实现只考虑group/order by,条件被concat到limit之后报语法错)。
	// limit后随数字/占位符/命名参数;offset须带rows(sqlserver);fetch须带first/next(oracle/db2),
	// 规避fetch_size类列名误判;在字面量掩码串上匹配,字面量内的limit不干扰。
	// update 2026-11-12 评审R1:尾边界用(?=\W|$)零宽前瞻——findTop实体top SQL以"limit <n>"结尾
	// 无尾随空白,原\W要求会漏配;数字须[0-9]+(单位数字在"limit 10"的1后停下同样漏配)
	private static final java.util.regex.Pattern PAGE_TAIL_PATTERN = java.util.regex.Pattern
			.compile("(?i)\\W(limit\\s+(\\?|:[\\w.]+|#\\[?[\\w.]+|[0-9]+)" + "|offset\\s+(\\?|:[\\w.]+|[0-9]+)\\s+rows"
					+ "|fetch\\s+(first|next))(?=\\W|$)");

	private static final Pattern WHERE_TAIL_PATTERN = Pattern.compile("(?i)\\b(group\\s+by|having|order\\s+by"
			+ "|limit\\s+(?:\\?|:[\\w.]+|[0-9]+)|offset\\s+(?:\\?|:[\\w.]+|[0-9]+)\\s+rows"
			+ "|fetch\\s+(?:first|next)|for\\s+(?:update|share)|lock\\s+in\\s+share\\s+mode"
			+ "|returning)(?=\\W|$)|\\boption\\s*\\(|[);]");
	private static final Pattern OR_PATTERN = Pattern.compile("(?i)\\bor\\b");
	private static final Pattern UNION_PATTERN = Pattern.compile("(?i)\\b(union|intersect|except|minus)\\b");

	/**
	 * 对最终执行sql和sql参数进行处理
	 * 
	 * @param sqlToyContext 支持getEntityMeta(tableName)获取表信息
	 * @param sqlToyConfig  传递原本的sql配置,可以通过获取paramNames判断是否sql中已经有相关参数
	 * @param operateType   search\page\top\random\count 等，
	 * @param sqlToyResult  存放了最终的sql 和paramValues
	 * @param entityClass   实体对象类型(只针对对象crud操作才有值、或者基于纯POJO的findEntity、findPageEntity、updateByQuery、deleteByQuery操作)
	 * @param dbType        当前数据库类型,通过DBType.xxx 进行对比
	 * @return
	 */
	@Override
	public SqlToyResult decorate(SqlToyContext sqlToyContext, SqlToyConfig sqlToyConfig, OperateType operateType,
			SqlToyResult sqlToyResult, Class entityClass, Integer dbType) {
		// 不存在统一字段处理、且是非对象实体操作，跳过
		if (sqlToyContext.getUnifyFieldsHandler() == null || entityClass == null) {
			return sqlToyResult;
		}
		EntityMeta entityMeta = sqlToyContext.getEntityMeta(entityClass);
		String tenantColumn = null;
		// @Tenant 注解模式标注某个字段是否为租户字段
		if (entityMeta.getTenantField() != null) {
			tenantColumn = entityMeta.getColumnName(entityMeta.getTenantField());
		}
		// 注意:如果租户字段是统一的，也可以通过下面方式判断表中是否有租户字段
		// tenantColumn = entityMeta.getColumnName("tenantId");
		if (tenantColumn == null) {
			return sqlToyResult;
		}
		// 授权租户信息为空不做过滤
		String[] tenants = sqlToyContext.getUnifyFieldsHandler().authTenants(entityClass, operateType);
		// 通过当前用户的租户id构造成授权租户id数组
		if (tenants == null || tenants.length == 0) {
			String userTenantId = sqlToyContext.getUnifyFieldsHandler().getUserTenantId();
			if (userTenantId != null) {
				tenants = new String[] { userTenantId };
			}
		}
		if (tenants == null || tenants.length == 0) {
			return sqlToyResult;
		}
		String sql = sqlToyResult.getSql();
		String sqlPrefix = "";
		String sqlSuffix = "";
		int originalStart = sql.indexOf(SqlToyConstants.MARK_ORIGINAL_START);
		int originalEnd = sql.indexOf(SqlToyConstants.MARK_ORIGINAL_END,
				originalStart + SqlToyConstants.MARK_ORIGINAL_START.length());
		if (originalStart >= 0 && originalEnd > originalStart) {
			int contentStart = originalStart + SqlToyConstants.MARK_ORIGINAL_START.length();
			sqlPrefix = sql.substring(0, contentStart);
			sqlSuffix = sql.substring(originalEnd);
			// 分页及取 top 的派生层可能只投影业务列，租户条件应在框架标记的原始查询层生效。
			sql = sql.substring(contentStart, originalEnd);
		}
		// 保留字处理(实际不会出现保留字用作租户)
		tenantColumn = ReservedWordsUtil.convertWord(tenantColumn, dbType);
		// 字面量掩码串与原串等长:where定位、"已有租户条件"检查、group by/order by定位均在掩码串上进行,
		// 规避字面量内的where/tenant_id=文本导致定位错位或误判已过滤而漏加租户条件(fail-open)
		boolean backslashEscape = SqlConfigParseUtils.isBackslashEscapeDialect(dbType);
		String maskedSql = SqlUtil.maskSqlQuotes(SqlUtil.maskSqlComments(sql, backslashEscape, dbType),
				backslashEscape, dbType);
		boolean filterSupported = operateType.equals(OperateType.load) || operateType.equals(OperateType.loadAll)
				|| operateType.equals(OperateType.update) || operateType.equals(OperateType.updateAll)
				|| operateType.equals(OperateType.delete) || operateType.equals(OperateType.deleteAll)
				|| operateType.equals(OperateType.unique) || operateType.equals(OperateType.saveOrUpdate)
				|| operateType.equals(OperateType.singleTable);
		if (filterSupported && UNION_PATTERN.matcher(maskedSql).find()) {
			throw new IllegalArgumentException(
					"tenant filter does not support SQL containing UNION/INTERSECT/EXCEPT/MINUS, please add tenant conditions explicitly or split the query");
		}
		// update 2026-12-13 按括号深度定位主查询的where:select列表/from/CTE中的子查询where位于括号内,
		// 不能作为拼接位置(原实现取首个where,子查询先出现时租户条件被拼进子查询,主表完全未过滤)。
		String topLevelMask = maskTopLevel(maskedSql, backslashEscape);
		int whereIndex = StringUtil.matchIndex(topLevelMask, "(?i)\\Wwhere\\W");
		// sql 在where后面已经有租户条件过滤，无需做处理(仅在顶层条件上判断,子查询内的tenant_id不算已过滤)
		if (whereIndex > 0
				&& StringUtil.matches(topLevelMask.substring(whereIndex), "(?i)\\W" + tenantColumn + "(\\s*\\=|\\s+in)")) {
			return sqlToyResult;
		}
		String where = " where ";
		String sqlPart = where;
		// 租户id来自应用实现的IUnifyFieldsHandler回调,值可能源自外部系统编码/迁移数据等不受框架控制的来源,
		// 拼入SQL字面量前必须将'转义为''(标准SQL转义,MySQL/PG/Oracle等通用),防止逃出字面量破坏租户隔离
		if (tenants.length == 1) {
			sqlPart = sqlPart.concat(tenantColumn).concat("='").concat(escapeQuote(tenants[0]))
					.concat(whereIndex > 0 ? "' and " : "' ");
		} else {
			StringBuilder tenantValues = new StringBuilder();
			for (String tenant : tenants) {
				if (tenantValues.length() > 0) {
					tenantValues.append(",");
				}
				tenantValues.append("'").append(escapeQuote(tenant)).append("'");
			}
			sqlPart = sqlPart.concat(tenantColumn).concat(" in (").concat(tenantValues.toString())
					.concat(whereIndex > 0 ? ") and " : ") ");
		}

		// 更精细的操作行为可以通过
		/*
		 * SqlExecuteStat.get().getResultType() 返回查询结果的类型(注意要判断一下null)，可用于其他延申应用场景
		 * SqlExecuteStat.get().getOperateDetailType()
		 * 枚举类型进行判断,主要是目前OperateType.singleTable区分度较低
		 */
		// 所有基于对象操作和查询、更新操作进行租户过滤
		if (filterSupported) {
			// 从where开始替换，避免select a,b from table where id=? for update 场景拼接在最后面是有错误的
			// 对象操作sql由框架生成，where前后是空白
			if (operateType.equals(OperateType.saveOrUpdate) && sql.indexOf(SqlToyConstants.MERGE_UPDATE) > 0) {
				// 截取merge into xxxx (select ?,? from dual) as tv on (alias.field=tv.xxx)
				// 中的具体alias
				// 构造成:merge into xxxx (select ?,? from dual) as tv on (alias.tenant_id=xxx and
				// alias.field=tv.xxx)
				int onTenantIndex = sql.indexOf(SqlToyConstants.MERGE_ALIAS_ON);
				int end = onTenantIndex + SqlToyConstants.MERGE_ALIAS_ON.length();
				String aliasName = sql.substring(end, sql.indexOf(".", end)).trim();
				// 去除where、租户字段加上表别名，末尾补充and跟后续条件衔接
				sqlPart = sqlPart.replaceFirst(where, "").replaceFirst(tenantColumn, aliasName + "." + tenantColumn);
				sql = sql.replaceFirst(SqlToyConstants.MERGE_ALIAS_ON_REGEX,
						SqlToyConstants.MERGE_ALIAS_ON.concat(sqlPart));
				sqlToyResult.setSql(sqlPrefix + sql + sqlSuffix);
			} else {
				// 可能是singleTable单表,没有where 条件
				if (whereIndex < 0) {
					// \\Wgroup,匹配到位置要往后移1位(定位在顶层掩码串上进行,规避子查询/字面量内的group by干扰)
					int groupByIndex = StringUtil.matchIndex(topLevelMask, SqlUtil.GROUP_BY_PATTERN);
					// \\Worder,匹配到位置要往后移1位
					int orderByIndex = StringUtil.matchIndex(topLevelMask, SqlUtil.ORDER_BY_PATTERN);
					// update 2026-11-12 分页尾缀(limit/offset rows/fetch first)同样须插在其前:
					// 无where的实体分页SQL已带limit尾缀,原实现concat到末尾致租户条件落在limit之后报语法错
					int pageTailIndex = StringUtil.matchIndex(topLevelMask, PAGE_TAIL_PATTERN);
					int insertIndex = groupByIndex;
					if (orderByIndex >= 0 && (insertIndex < 0 || orderByIndex < insertIndex)) {
						insertIndex = orderByIndex;
					}
					if (pageTailIndex >= 0 && (insertIndex < 0 || pageTailIndex < insertIndex)) {
						insertIndex = pageTailIndex;
					}
					if (insertIndex < 0) {
						sql = sql.concat(sqlPart);
					} else {
						sql = sql.substring(0, insertIndex + 1).concat(sqlPart).concat(sql.substring(insertIndex + 1));
					}
				} else {
					// update 2026-9-9 按掩码串定位的原位替换where词本身:规避字面量内的where被replaceFirst误替换
					// 复用上方matchIndex已定位的whereIndex(命中串"\Wwhere\W"恒为定长7,词本身区间即[start+1,start+6)),消除原实现每查询一次的Pattern.compile
					// 与未检查的find()(未命中时start()会抛IllegalStateException)
					String conditionMask = topLevelMask.substring(whereIndex + 6);
					Matcher tailMatcher = WHERE_TAIL_PATTERN.matcher(conditionMask);
					int conditionEnd = tailMatcher.find() ? tailMatcher.start() : conditionMask.length();
					if (OR_PATTERN.matcher(conditionMask.substring(0, conditionEnd)).find()) {
						int end = whereIndex + 6 + conditionEnd;
						sql = sql.substring(0, whereIndex + 1) + sqlPart + "("
								+ sql.substring(whereIndex + 6, end) + "\n) " + sql.substring(end);
					} else {
						sql = new StringBuilder(sql).replace(whereIndex + 1, whereIndex + 6, sqlPart).toString();
					}
				}
				sqlToyResult.setSql(sqlPrefix + sql + sqlSuffix);
			}
		}
		// 通过表名获取entityMeta、并判断表里面是否有租户字段
		// EntityMeta entityMeta = sqlToyContext.getEntityMeta(tableName);
		// if (entityMeta.getColumnName("tenantId") != null)
		// 针对sql查询，你可以解析sql获得表名称，判断这个表是否有租户字段
		return sqlToyResult;
	}

	// 按括号深度生成顶层掩码串:括号内(子查询/函数实参/分组条件)与引号内容等长掩为空白,只保留顶层关键字。
	// where/group by/order by/分页尾缀的定位都基于该串,避免子查询中先出现的同名关键字被误判为主查询子句。
	private static String maskTopLevel(String maskedSql, boolean backslashEscape) {
		char[] chars = maskedSql.toCharArray();
		int depth = 0;
		int i = 0;
		while (i < chars.length) {
			char current = chars[i];
			if (current == '\'' || current == '"' || current == '`') {
				int end = findQuoteEnd(chars, i, current, backslashEscape);
				for (int k = i; k <= end; k++) {
					chars[k] = ' ';
				}
				i = end + 1;
				continue;
			}
			if (current == '[') {
				int end = findBracketEnd(chars, i);
				for (int k = i; k <= end; k++) {
					chars[k] = ' ';
				}
				i = end + 1;
				continue;
			}
			if (current == '(') {
				depth++;
				if (depth > 1) {
					chars[i] = ' ';
				}
				i++;
				continue;
			}
			if (current == ')') {
				if (depth > 0) {
					depth--;
					chars[i] = ' ';
				}
				i++;
				continue;
			}
			if (depth > 0) {
				chars[i] = ' ';
			}
			i++;
		}
		return new String(chars);
	}

	// 引号内容整体掩码;单引号内容已被maskLiterals置空(空串''在此直接闭合),双引号/反引号按成对转义处理;
	// 未闭合时掩到末尾
	private static int findQuoteEnd(char[] chars, int start, char quote, boolean backslashEscape) {
		int i = start + 1;
		while (i < chars.length) {
			char current = chars[i];
			if (quote == '\'') {
				// 单引号内容已掩为空白,下一个单引号即闭合(避免把空串''误判成转义对而吞掉后续条件)
				if (current == '\'') {
					return i;
				}
				i++;
				continue;
			}
			if (backslashEscape && current == '\\' && i + 1 < chars.length) {
				i += 2;
				continue;
			}
			if (current == quote) {
				if (i + 1 < chars.length && chars[i + 1] == quote) {
					i += 2;
					continue;
				}
				return i;
			}
			i++;
		}
		return chars.length - 1;
	}

	// sqlserver方括号标识符(]]转义)整体掩码;未闭合时掩到末尾
	private static int findBracketEnd(char[] chars, int start) {
		int i = start + 1;
		while (i < chars.length) {
			if (chars[i] == ']') {
				if (i + 1 < chars.length && chars[i + 1] == ']') {
					i += 2;
					continue;
				}
				return i;
			}
			i++;
		}
		return chars.length - 1;
	}

	/**
	 * 如果是租户隔离场景，涉及saveOrUpdate，尤其是oracle等数据库merge into 中的on 条件则不能进行update操作
	 * 
	 * @param entityMeta
	 * @param operateType
	 * @return
	 */
	public String[] tenantFieldNames(EntityMeta entityMeta, OperateType operateType) {
		// 要获取具体class可以通过 entityMeta.getEntityClass() 获取
		// 也可以无需判断operateType
		if (operateType.equals(OperateType.saveOrUpdate) && entityMeta.getTenantField() != null) {
			// 也可以直接return new String[]{"tenantId"};
			return new String[] { entityMeta.getTenantField() };
		}
		return null;
	}

	/**
	 * 租户值拼入SQL字面量前的转义:'→''(标准SQL转义,主流数据库通用)
	 * 
	 * @param tenant
	 * @return
	 */
	private static String escapeQuote(String tenant) {
		return (tenant == null) ? "" : tenant.replace("'", "''");
	}
}
