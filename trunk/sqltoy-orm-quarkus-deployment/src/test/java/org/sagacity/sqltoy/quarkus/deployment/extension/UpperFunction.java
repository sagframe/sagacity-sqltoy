package org.sagacity.sqltoy.quarkus.deployment.extension;

import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

import org.sagacity.sqltoy.plugins.function.IFunction;

/**
 * @project sagacity-sqltoy
 * @description 测试用应用内函数转换器:把 sqltoy_upper(x) 转为 upper(x)。函数类位于应用自身(Quarkus 下在子加载器),
 *              用于验证 function-converts 按类名加载应用内函数类的路径(TCCL 优先)在 Quarkus 下畅通,
 *              以及构建期对该类的 native 反射登记。
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
public class UpperFunction extends IFunction {

	private static final Pattern REGEX = Pattern.compile("(?i)\\W(sqltoy_upper)\\(");

	private static final AtomicLong WRAPPED = new AtomicLong();

	@Override
	public String dialects() {
		return ALL;
	}

	@Override
	public Pattern regex() {
		return REGEX;
	}

	@Override
	public String wrap(int dialect, String functionName, boolean hasArgs, String... args) {
		if (args == null || args.length == 0) {
			return IGNORE;
		}
		WRAPPED.incrementAndGet();
		return wrapArgs("upper", args);
	}

	/**
	 * @return 本函数被实际用于转换的次数(断言应用内函数类确实被加载并生效)
	 */
	public static long wrappedCount() {
		return WRAPPED.get();
	}
}
