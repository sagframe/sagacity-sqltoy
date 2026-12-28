package org.sagacity.sqltoy.config;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import org.sagacity.sqltoy.config.model.SqlToyResult;
import org.sagacity.sqltoy.utils.CollectionUtil;

/**
 * processSql 结构段结果缓存:键为 {@code 展开后SQL文本|presenceSig|反斜杠约定}(文本与签名间用
 * 不可见分隔符隔离),值为裁剪后 SQL + 剩余参数名。框架执行路径下 {@code @include} 已由 SqlScriptLoader 展开,故
 * include 片段文本天然进入键;不同展开文本不会互相命中。
 * <p>
 * 默认开启;可通过 {@link #setEnabled(boolean)} 关闭以便等价性对比。容量有界,超限按
 * {@link CollectionUtil#putBounded} 淘汰。含
 * {@code @if}/{@code @loop}/{@code is :param} 的 SQL 不会写入(见
 * {@code SqlConfigParseUtils} 排除规则)。 本缓存为JVM级共享表,不随单个
 * {@link org.sagacity.sqltoy.SqlToyContext#destroy()} 清空, 需要整体重置时显式调用
 * {@link #clear()}。
 * </p>
 */
public final class ProcessSqlStructureCache {

	private static final int MAX_ENTRIES = 2048;
	private static final AtomicBoolean ENABLED = new AtomicBoolean(true);
	private static final ConcurrentHashMap<String, Entry> CACHE = new ConcurrentHashMap<String, Entry>();

	private ProcessSqlStructureCache() {
	}

	public static boolean isEnabled() {
		return ENABLED.get();
	}

	public static void setEnabled(boolean enabled) {
		ENABLED.set(enabled);
	}

	public static void clear() {
		CACHE.clear();
	}

	public static Entry get(String cacheKey) {
		if (!isEnabled() || cacheKey == null) {
			return null;
		}
		return CACHE.get(cacheKey);
	}

	public static void put(String cacheKey, Entry entry) {
		if (!isEnabled() || cacheKey == null || entry == null) {
			return;
		}
		CollectionUtil.putBounded(CACHE, cacheKey, entry, MAX_ENTRIES);
	}

	public static int size() {
		return CACHE.size();
	}

	/**
	 * 结构段缓存条目:SQL 已完成 loop/named/null/blank;参数名用于命中后按活值重绑。
	 */
	public static final class Entry {
		private final String sql;
		private final String[] paramNames;

		public Entry(String sql, String[] paramNames) {
			this.sql = sql;
			this.paramNames = paramNames == null ? new String[0] : paramNames.clone();
		}

		public String getSql() {
			return sql;
		}

		public String[] getParamNames() {
			return paramNames.clone();
		}

		public SqlToyResult toResult(String[] liveParamsNamedOrder, Object[] liveParamsValue) {
			// 结构段已把所有参数剔除时,未缓存路径得到的是空数组而非null(matchNamedParam对空参数名清单
			// 在实参非空时返回null);此处显式还原空数组,避免命中后参数形态从 Object[0] 变成 null,
			// 影响下游 length/拦截器对"无参数"的判断。
			if (paramNames.length == 0) {
				return new SqlToyResult(sql, new Object[0]);
			}
			Object[] values = SqlConfigParseUtils.matchNamedParam(paramNames, liveParamsNamedOrder, liveParamsValue);
			return new SqlToyResult(sql, values);
		}
	}
}
