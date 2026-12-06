package org.sagacity.sqltoy.plugins.formater.impl;

import java.lang.reflect.Method;

import org.sagacity.sqltoy.plugins.formater.SqlFormater;
import org.sagacity.sqltoy.utils.BeanUtil;

/**
 * @project sagacity-sqltoy
 * @description 对sql进行格式化,默认提供基于阿里的druid进行sql输出格式化
 * @author zhongxuchen
 * @version v1.0,Date:2023-02-03
 * @modify Date:2023-02-03,修改说明
 * @modify Date:2026-12-06 druid 为 optional 依赖:缺失或格式化失败时回退原文,避免 debug 报告因
 *         NoClassDefFoundError(非 Exception)打断业务链路;反射方法只解析一次并缓存
 */
public class DefaultSqlFormater implements SqlFormater {

	private static volatile Method formatMethod;

	private static volatile boolean formatMethodResolved;

	@Override
	public String format(String sql, String dialect) {
		Method method = resolveFormatMethod();
		if (method == null) {
			return sql;
		}
		try {
			return (String) method.invoke(null, sql, dialect);
		} catch (LinkageError | Exception e) {
			// 格式化失败/Druid 内部依赖缺失均回退原文;不用 Throwable,避免吞掉致命错误
			return sql;
		}
	}

	/**
	 * 反射解析 SQLUtils.format 并缓存;druid 缺失或无该方法时返回 null,后续直接走回退
	 */
	private static Method resolveFormatMethod() {
		if (!formatMethodResolved) {
			synchronized (DefaultSqlFormater.class) {
				if (!formatMethodResolved) {
					try {
						Class<?> sqlUtils;
						try {
							// 保留直接字面量调用:GraalVM 会常量折叠并自动登记该类/方法,改走工具方法会丢失该优化
							sqlUtils = Class.forName("com.alibaba.druid.sql.SQLUtils");
						} catch (ClassNotFoundException e) {
							// 非单一 classloader 容器:回退 TCCL 优先解析
							sqlUtils = BeanUtil.loadClass("com.alibaba.druid.sql.SQLUtils", null);
						}
						formatMethod = sqlUtils.getMethod("format", String.class, String.class);
					} catch (LinkageError | Exception e) {
						formatMethod = null;
					}
					formatMethodResolved = true;
				}
			}
		}
		return formatMethod;
	}
}
