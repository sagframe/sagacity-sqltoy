package org.sagacity.sqltoy.quarkus.deployment.extension;

import java.util.concurrent.atomic.AtomicLong;

import org.sagacity.sqltoy.plugins.FirstBizCodeTrace;

/**
 * @project sagacity-sqltoy
 * @description 测试用首调定位器:记录调用并返回最后一个非 sqltoy 框架栈帧,验证 first-biz-code-trace
 *              按类名装配并生效
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
public class RecordingFirstBizCodeTrace implements FirstBizCodeTrace {

	private static final AtomicLong CALLED = new AtomicLong();

	@Override
	public StackTraceElement getFirstTrace(StackTraceElement[] stackTraceElements) {
		CALLED.incrementAndGet();
		for (int i = stackTraceElements.length - 1; i > 0; i--) {
			if (!stackTraceElements[i].getClassName().startsWith("org.sagacity.sqltoy")) {
				return stackTraceElements[i];
			}
		}
		return stackTraceElements[0];
	}

	public static long called() {
		return CALLED.get();
	}
}
