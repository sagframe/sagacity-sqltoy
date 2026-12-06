package org.sagacity.sqltoy.quarkus.deployment.extension;

import java.util.concurrent.atomic.AtomicLong;

import org.sagacity.sqltoy.plugins.formater.SqlFormater;

/**
 * @project sagacity-sqltoy
 * @description 测试用 SQL 格式化器:记录 format 调用次数,验证 sql-formater 按类名装配且 debug 打印时被使用
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
public class RecordingSqlFormater implements SqlFormater {

	private static final AtomicLong FORMATS = new AtomicLong();

	@Override
	public String format(String sql, String dialect) {
		FORMATS.incrementAndGet();
		return sql;
	}

	public static long formats() {
		return FORMATS.get();
	}
}
