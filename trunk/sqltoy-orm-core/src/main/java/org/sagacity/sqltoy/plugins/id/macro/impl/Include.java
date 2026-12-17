package org.sagacity.sqltoy.plugins.id.macro.impl;

import java.util.Map;

import org.sagacity.sqltoy.SqlToyConstants;
import org.sagacity.sqltoy.config.SqlConfigParseUtils;
import org.sagacity.sqltoy.config.model.SqlToyConfig;
import org.sagacity.sqltoy.plugins.id.macro.AbstractMacro;
import org.sagacity.sqltoy.utils.BeanUtil;
import org.sagacity.sqltoy.utils.DataSourceUtils;
import org.sagacity.sqltoy.utils.DataSourceUtils.Dialect;
import org.sagacity.sqltoy.utils.StringUtil;

/**
 * @description 借助id宏功能提供一个sql引用另外一个sql构成一个大sql的功能
 *              <p>
 *              <li>@include(id="adb") where xxx=:xxx</li>
 *              <li>@include("abc") where xxx=:xxx</li>
 *              </p>
 * 
 * @author zhongxuchen
 * @version v1.0,Date:2023-02-01
 */
public class Include extends AbstractMacro {

	/** 框架支持的方言名(含 postgres/mssql 等别名):用于判断 include sqlId 是否存在方言变体 */
	private static final String[] DIALECTS = DataSourceUtils.DBNameTypeMap.keySet().toArray(new String[0]);

	/** 线程内标记:本次 include 展开是否命中了方言变体/存在方言变体 */
	private static final ThreadLocal<Boolean> DIALECT_SENSITIVE = new ThreadLocal<Boolean>();

	/**
	 * loader 展开前开启方言敏感性跟踪。
	 */
	public static void beginDialectSensitiveTracking() {
		DIALECT_SENSITIVE.set(Boolean.FALSE);
	}

	/**
	 * loader 展开后结束跟踪。
	 *
	 * @return true 表示本次 include 展开存在方言变体(当前命中或已存在其它方言变体)
	 */
	public static boolean endDialectSensitiveTracking() {
		boolean sensitive = Boolean.TRUE.equals(DIALECT_SENSITIVE.get());
		DIALECT_SENSITIVE.remove();
		return sensitive;
	}

	@Override
	public String execute(String[] params, Map<String, Object> keyValues, Object paramValues, String preSql,
			String dialect) {
		if (params.length == 0) {
			return "";
		}
		String sqlId = params[0].replaceAll("\"|\'", "").trim();
		if ("".equals(sqlId)) {
			return "";
		}
		// id="xxx" 模式，切取xxxx
		if (sqlId.contains("=")) {
			sqlId = sqlId.substring(sqlId.indexOf("=") + 1).trim();
		}
		// @include(:paramName) 特殊模式
		if (sqlId.startsWith(":")) {
			// 取出参数名称
			String paramName = sqlId.substring(1).trim();
			if (paramValues == null) {
				return "@blank(:".concat(paramName).concat(")");
			}
			Object paramValue = BeanUtil.reflectBeanToAry(paramValues, new String[] { paramName })[0];
			if (StringUtil.isBlank(paramValue)) {
				return "@blank(:".concat(paramName).concat(")");
			}
			// 输出sql
			return paramValue.toString();
		}
		SqlToyConfig sqlToyConfig = getSqlToyConfig(keyValues, sqlId, dialect);
		if (sqlToyConfig == null) {
			return "(sqlId='" + sqlId + "' not exists!)";
		}
		// 不支持@include(id="abc") where xxx=:xx,"abc" 对应的sql中还包含@include
		// 容易造成死循环
		if (StringUtil.matches(sqlToyConfig.getSql(), SqlToyConstants.INCLUDE_PATTERN)) {
			return "(not support @include(sqlId) multinest!)";
		}
		String sourceSql = sqlToyConfig.getSourceSql();
		if (sourceSql == null) {
			return sqlToyConfig.getSql();
		}
		return sqlToyConfig.isHasFast() ? SqlConfigParseUtils.unwrapFastSql(sourceSql) : sourceSql;
	}

	/**
	 * 增加对数据库方言的适配
	 * 
	 * @param sqlCache
	 * @param sqlId
	 * @param dialect
	 * @return
	 */
	private SqlToyConfig getSqlToyConfig(Map<String, Object> sqlCache, String sqlId, String dialect) {
		SqlToyConfig result = null;
		if (StringUtil.isNotBlank(dialect)) {
			// sqlId_dialect
			result = (SqlToyConfig) sqlCache.get(sqlId.concat("_").concat(dialect));
			// dialect_sqlId
			if (result == null) {
				result = (SqlToyConfig) sqlCache.get(dialect.concat("_").concat(sqlId));
			}
			// 兼容一下sqlserver的命名
			if (result == null && dialect.equals(Dialect.SQLSERVER)) {
				result = (SqlToyConfig) sqlCache.get(sqlId.concat("_mssql"));
				if (result == null) {
					result = (SqlToyConfig) sqlCache.get("mssql_".concat(sqlId));
				}
			} // 兼容一下postgres的命名
			if (result == null && dialect.equals(Dialect.POSTGRESQL)) {
				result = (SqlToyConfig) sqlCache.get(sqlId.concat("_postgres"));
				if (result == null) {
					result = (SqlToyConfig) sqlCache.get("postgres_".concat(sqlId));
				}
			} // 兼容oracle11版本方言,获取不到用oracle命名的sql再次获取
			if (result == null && dialect.equals(Dialect.ORACLE11)) {
				result = (SqlToyConfig) sqlCache.get(sqlId.concat("_").concat(Dialect.ORACLE));
				if (result == null) {
					result = (SqlToyConfig) sqlCache.get(Dialect.ORACLE.concat("_").concat(sqlId));
				}
			} // 兼容postgresql14版本方言,获取不到用postgresql命名的sql再次获取
			if (result == null && dialect.equals(Dialect.POSTGRESQL14)) {
				result = (SqlToyConfig) sqlCache.get(sqlId.concat("_").concat(Dialect.POSTGRESQL));
				if (result == null) {
					result = (SqlToyConfig) sqlCache.get(Dialect.POSTGRESQL.concat("_").concat(sqlId));
				}
			} // 兼容mysql57版本方言,获取不到用mysql命名的sql再次获取
			if (result == null && dialect.equals(Dialect.MYSQL57)) {
				result = (SqlToyConfig) sqlCache.get(sqlId.concat("_").concat(Dialect.MYSQL));
				if (result == null) {
					result = (SqlToyConfig) sqlCache.get(Dialect.MYSQL.concat("_").concat(sqlId));
				}
			}
		}
		// base 条目按旧逻辑在变体查找之后获取:热加载与查询并发时尽量返回最新配置
		SqlToyConfig base = (SqlToyConfig) sqlCache.get(sqlId);
		if (result == null) {
			result = base;
		}
		// 当前命中方言变体,或该 sqlId 存在任一其它方言变体,都不能把父 SQL 展开结果按单一 key 回写
		// 仅 loader 开启跟踪时记录,避免直接使用 include 宏时留下 ThreadLocal
		if (DIALECT_SENSITIVE.get() != null && (result != base || hasDialectVariant(sqlCache, sqlId))) {
			DIALECT_SENSITIVE.set(Boolean.TRUE);
		}
		return result;
	}

	/**
	 * 判断被 include 的 sqlId 是否存在 {@code sqlId_dialect} 或 {@code dialect_sqlId} 变体。
	 * 仅检查框架已知方言名,避免把普通复合 sqlId 误判为变体;未知自定义方言不在支持范围。
	 */
	private static boolean hasDialectVariant(Map<String, Object> sqlCache, String sqlId) {
		for (String dialect : DIALECTS) {
			if (sqlCache.containsKey(sqlId.concat("_").concat(dialect))
					|| sqlCache.containsKey(dialect.concat("_").concat(sqlId))) {
				return true;
			}
		}
		return false;
	}
}
