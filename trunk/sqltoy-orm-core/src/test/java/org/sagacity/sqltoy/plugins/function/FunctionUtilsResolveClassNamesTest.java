package org.sagacity.sqltoy.plugins.function;

import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * functionConverts 配置的类名解析规则(AOT 登记与运行期实例化共用同一解析):
 * default 展开、简写映射、内置函数旧包路径归一、应用自定义类原样保留、按简单类名去重。
 */
@DisplayName("functionConverts类名解析")
public class FunctionUtilsResolveClassNamesTest {

	private static final String IMPL = "org.sagacity.sqltoy.plugins.function.impl.";

	@Test
	@DisplayName("default/defaults 展开为内置默认集")
	public void defaultKeywordExpandsToBuiltIns() {
		List<String> resolved = FunctionUtils.resolveFunctionClassNames(Arrays.asList("default"));
		assertTrue(resolved.contains(IMPL + "Nvl"));
		assertTrue(resolved.contains(IMPL + "SubStr"));
		assertEquals(FunctionUtils.resolveFunctionClassNames(Arrays.asList("defaults")), resolved);
	}

	@Test
	@DisplayName("简写映射为内置实现类")
	public void shortNamesMapToBuiltIns() {
		assertEquals(Arrays.asList(IMPL + "Nvl", IMPL + "SubStr"),
				FunctionUtils.resolveFunctionClassNames(Arrays.asList("nvl,substr")));
	}

	@Test
	@DisplayName("内置函数的旧包路径归一到当前包")
	public void legacyBuiltInPackageIsNormalized() {
		assertEquals(Arrays.asList(IMPL + "Nvl"),
				FunctionUtils.resolveFunctionClassNames(Arrays.asList("org.sagacity.sqltoy.config.function.impl.Nvl")));
	}

	@Test
	@DisplayName("应用自定义函数类原样保留(即使位于 org.sagacity.sqltoy 命名空间下)")
	public void applicationFunctionClassIsPreserved() {
		// 原实现把 org.sagacity.sqltoy 前缀的任意类名都改写成内置包路径,自定义类被改成不存在的内置类后
		// 整份 functionConverts 加载失败被丢弃,所有函数方言转换静默失效
		String custom = "org.sagacity.sqltoy.quarkus.deployment.extension.UpperFunction";
		assertEquals(Arrays.asList(custom), FunctionUtils.resolveFunctionClassNames(Arrays.asList(custom)));
		assertEquals(Arrays.asList("com.acme.fn.MyFunction"),
				FunctionUtils.resolveFunctionClassNames(Arrays.asList("com.acme.fn.MyFunction")));
	}

	@Test
	@DisplayName("自定义类与 default 共存:自定义在前,内置补齐在后")
	public void customClassCoexistsWithDefault() {
		String custom = "org.sagacity.sqltoy.myapp.UpperFunction";
		List<String> resolved = FunctionUtils.resolveFunctionClassNames(Arrays.asList(custom, "default"));
		assertEquals(custom, resolved.get(0));
		assertTrue(resolved.contains(IMPL + "Nvl"));
	}

	@Test
	@DisplayName("按简单类名去重:自定义同名函数覆盖内置")
	public void dedupeBySimpleNameKeepsCustomFirst() {
		List<String> resolved = FunctionUtils.resolveFunctionClassNames(Arrays.asList("com.acme.fn.Nvl", "default"));
		assertEquals("com.acme.fn.Nvl", resolved.get(0));
		assertEquals(1, resolved.stream().filter(name -> name.endsWith(".Nvl")).count());
	}

	@Test
	@DisplayName("逗号与分号均可分隔,空白项剔除")
	public void commaAndSemicolonSeparators() {
		assertEquals(Arrays.asList(IMPL + "Nvl", IMPL + "Trim"),
				FunctionUtils.resolveFunctionClassNames(Arrays.asList(" nvl ; trim ", " , ")));
	}

	@Test
	@DisplayName("空入参返回空清单")
	public void emptyInputReturnsEmptyList() {
		assertTrue(FunctionUtils.resolveFunctionClassNames(null).isEmpty());
		assertTrue(FunctionUtils.resolveFunctionClassNames(Arrays.asList()).isEmpty());
	}
}
