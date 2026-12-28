package org.sagacity.sqltoy.config;

import java.util.Collection;
import java.util.Locale;
import java.util.Set;

import org.sagacity.sqltoy.utils.CollectionUtil;
import org.sagacity.sqltoy.utils.StringUtil;

/**
 * processSql 结构缓存的参数 presence 分类与签名。
 * <p>
 * 结构段({@code #[]} / {@code @blank} 裁剪)仅随「参数是否缺失」变化: {@code null}、空集合、空数组
 * 均剔除片段;空白串与其它非空值均保留片段。故签名将 NULL/EMPTY 塌缩为 missing({@code 0}), 将 BLANK/PRESENT
 * 塌缩为 present({@code 1})。{@code @loop} 参数额外编码集合 size。
 * </p>
 * <p>
 * 注意:本二分<strong>不</strong>覆盖 {@code #[… is :x]} / {@code is not :x}(null
 * 保留、空集合剔除等)。 含此类谓词的 SQL 由 {@code SqlConfigParseUtils} 整句排除出结构缓存。
 * </p>
 */
public final class ProcessSqlPresence {

	private ProcessSqlPresence() {
	}

	/**
	 * 细粒度分类(便于测试与文档);签名编码时会塌缩为 MISSING / PRESENT。
	 */
	public enum Kind {
		NULL, EMPTY, BLANK, PRESENT;

		/** 结构缓存用的二分:缺失则裁剪 {@code #[]}。 */
		public boolean missing() {
			return this == NULL || this == EMPTY;
		}
	}

	public static Kind classify(Object value) {
		if (value == null) {
			return Kind.NULL;
		}
		if (value.getClass().isArray() && CollectionUtil.convertArray(value).length == 0) {
			return Kind.EMPTY;
		}
		if (value instanceof Collection && ((Collection<?>) value).isEmpty()) {
			return Kind.EMPTY;
		}
		if (value instanceof CharSequence && StringUtil.isBlank(value.toString())) {
			return Kind.BLANK;
		}
		return Kind.PRESENT;
	}

	/**
	 * 生成结构缓存用 presence 签名(不含 sqlKey;调用方自行拼接)。
	 *
	 * @param paramsNamed    参数名(与值一一对应)
	 * @param paramsValue    参数值
	 * @param loopParamNames 需要附加 size 的 {@code @loop} 参数名(小写);null 表示无
	 * @return 稳定签名字符串
	 */
	public static String signature(String[] paramsNamed, Object[] paramsValue, Set<String> loopParamNames) {
		return signature(paramsNamed, paramsValue, loopParamNames, null);
	}

	/**
	 * @param dialect 参与键隔离;null 与空白按空串
	 */
	public static String signature(String[] paramsNamed, Object[] paramsValue, Set<String> loopParamNames,
			String dialect) {
		StringBuilder sb = new StringBuilder(64);
		sb.append(dialect == null ? "" : dialect.trim().toLowerCase(Locale.ROOT));
		sb.append('|');
		if (paramsNamed == null || paramsNamed.length == 0) {
			sb.append('-');
			return sb.toString();
		}
		int valueLen = paramsValue == null ? 0 : paramsValue.length;
		for (int i = 0; i < paramsNamed.length; i++) {
			if (i > 0) {
				sb.append(',');
			}
			String name = paramsNamed[i] == null ? "" : paramsNamed[i].toLowerCase(Locale.ROOT);
			Object value = i < valueLen ? paramsValue[i] : null;
			Kind kind = classify(value);
			sb.append(name).append('=').append(kind.missing() ? '0' : '1');
			if (loopParamNames != null && containsIgnoreCase(loopParamNames, name)) {
				sb.append('#').append(sizeOf(value));
			}
		}
		return sb.toString();
	}

	private static boolean containsIgnoreCase(Set<String> names, String name) {
		if (names.contains(name)) {
			return true;
		}
		for (String item : names) {
			if (item != null && item.toLowerCase(Locale.ROOT).equals(name)) {
				return true;
			}
		}
		return false;
	}

	private static int sizeOf(Object value) {
		if (value == null) {
			return 0;
		}
		if (value.getClass().isArray()) {
			return CollectionUtil.convertArray(value).length;
		}
		if (value instanceof Collection) {
			return ((Collection<?>) value).size();
		}
		return 0;
	}
}
