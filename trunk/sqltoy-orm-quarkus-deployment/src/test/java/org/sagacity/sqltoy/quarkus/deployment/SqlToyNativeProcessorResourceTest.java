package org.sagacity.sqltoy.quarkus.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import io.quarkus.deployment.builditem.nativeimage.NativeImageResourceBuildItem;
import io.quarkus.deployment.builditem.nativeimage.NativeImageResourcePatternsBuildItem;

/**
 * @project sagacity-sqltoy
 * @description native 密钥资源名归一单测:core 对 `classpath:` 前缀大小写不敏感且忽略起始"/",
 *              构建期登记须同口径,否则 native 镜像内资源名对不上、启动才暴露。 资源名 glob 转义单测:登记项是 glob
 *              模式,真实资源名里的 ? [ ] { } 是 Graal 的 glob 元字符, 未转义会被判非法模式导致 native
 *              构建失败
 */
@DisplayName("native资源名归一与glob转义")
public class SqlToyNativeProcessorResourceTest {

	@Test
	@DisplayName("classpath:前缀大小写不敏感,前导斜杠被去掉")
	public void classpathPrefixIsNormalizedLikeCore() {
		assertEquals("keys/public.txt", SqlToyNativeProcessor.toClasspathResource("classpath:keys/public.txt"));
		assertEquals("keys/public.txt", SqlToyNativeProcessor.toClasspathResource(" classpath:/keys/public.txt "));
		assertEquals("keys/public.txt", SqlToyNativeProcessor.toClasspathResource("ClassPath:keys/public.txt"));
	}

	@Test
	@DisplayName("非classpath形态或空资源返回null(值为密钥内容/文件系统路径)")
	public void nonClasspathValuesAreIgnored() {
		assertNull(SqlToyNativeProcessor.toClasspathResource("keys/public.txt"));
		assertNull(SqlToyNativeProcessor.toClasspathResource("/opt/keys/public.txt"));
		assertNull(SqlToyNativeProcessor.toClasspathResource("classpath:"));
		assertNull(SqlToyNativeProcessor.toClasspathResource("classpath:///"));
		assertNull(SqlToyNativeProcessor.toClasspathResource(""));
	}

	@Test
	@DisplayName("资源名里的glob元字符?[]{}被转义,*留给Quarkus,普通名不变")
	public void globMetaCharactersInResourceNamesAreEscaped() {
		assertEquals("sqltoy/\\[demo\\]staff.sql.xml",
				SqlToyNativeProcessor.escapeResourceGlob("sqltoy/[demo]staff.sql.xml"));
		assertEquals("sqltoy/brace\\{x\\}.sql.xml",
				SqlToyNativeProcessor.escapeResourceGlob("sqltoy/brace{x}.sql.xml"));
		assertEquals("sqltoy/question\\?mark.sql.xml",
				SqlToyNativeProcessor.escapeResourceGlob("sqltoy/question?mark.sql.xml"));
		// * 由 Quarkus 的 NativeImageResourceConfigStep 统一转义,此处不重复处理(否则双重转义)
		assertEquals("sqltoy/a*b.sql.xml", SqlToyNativeProcessor.escapeResourceGlob("sqltoy/a*b.sql.xml"));
		// 空格/#/%/+/中文都不是 glob 元字符,原样返回
		assertEquals("sqltoy/my file.sql.xml", SqlToyNativeProcessor.escapeResourceGlob("sqltoy/my file.sql.xml"));
		assertEquals("sqltoy/hash#tag.sql.xml", SqlToyNativeProcessor.escapeResourceGlob("sqltoy/hash#tag.sql.xml"));
		assertEquals("sqltoy/中文文件.sql.xml", SqlToyNativeProcessor.escapeResourceGlob("sqltoy/中文文件.sql.xml"));
	}

	@Test
	@DisplayName("登记清单转义元字符,内置目录glob模式保持原样")
	public void registerNativeResourcesEscapesNamesButKeepsGlobs() {
		SqlToyNativeResourcesBuildItem resources = new SqlToyNativeResourcesBuildItem(
				List.of("sqltoy/[demo]staff.sql.xml", "sqltoy/staff.sql.xml"), List.of("translates/a-translate.xml"));
		List<NativeImageResourceBuildItem> produced = new ArrayList<>();
		List<NativeImageResourcePatternsBuildItem> patterns = new ArrayList<>();
		new SqlToyNativeProcessor().registerNativeResources(resources, produced::add, patterns::add);
		assertEquals(1, produced.size());
		assertEquals(List.of("sqltoy/\\[demo\\]staff.sql.xml", "sqltoy/staff.sql.xml", "translates/a-translate.xml"),
				produced.get(0).getResources());
		// 内置目录模式是有意为之的 glob,不能被转义
		assertTrue(patterns.get(0).getIncludeGlobs().contains("sqltoy/**"));
	}
}
