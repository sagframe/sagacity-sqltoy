package org.sagacity.sqltoy.integration.aot;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.configure.SqlToyContextProperties;
import org.springframework.aot.generate.GeneratedClasses;
import org.springframework.aot.generate.GeneratedFiles;
import org.springframework.aot.generate.GeneratedResources;
import org.springframework.aot.generate.GenerationContext;
import org.springframework.aot.generate.InMemoryGeneratedFiles;
import org.springframework.aot.hint.MemberCategory;
import org.springframework.aot.hint.RuntimeHints;
import org.springframework.aot.hint.TypeHint;
import org.springframework.beans.factory.aot.BeanFactoryInitializationAotContribution;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

/**
 * SqltoyBeanFactoryInitializationAotProcessor 单元测试:模拟 AOT 构建期的 beanFactory 形态
 * (refreshForAotProcessing 只注册 environment 单例,不注册 BeanPostProcessor、不预实例化单例,
 * 
 * @ConfigurationProperties bean 不可依赖),验证贡献从 Environment 绑定 spring.sqltoy 配置并注册
 *                          实体扫描、动态资源 pattern、扩展类与集成类反射 hints(6.0.8 GraalVM 增强)
 */
public class SqltoyAotHintsTest {

	/** 扩展类夹具:按类名配置的扩展点只需可被 Class.forName 加载即可注册反射 hints */
	public static class AotTestFieldsHandler {
	}

	@Test
	void bindsPropertiesFromEnvironmentAndRegistersHints() {
		Map<String, Object> props = new HashMap<>();
		props.put("spring.sqltoy.packagesToScan", "org.sagacity.sqltoy.integration.aot.entity");
		// 多目录:中英文逗号、分号分隔
		props.put("spring.sqltoy.sqlResourcesDir", "classpath:com/sqltoy/aot-test，classpath:sqltoy-ext");
		props.put("spring.sqltoy.sqlResources[0]", "classpath:com/sqltoy/explicit.sql.xml");
		props.put("spring.sqltoy.translateConfig", "classpath:translate-test/my-translate.xml");
		props.put("spring.sqltoy.securePrivateKey", "classpath:mock/aot_private.key");
		props.put("spring.sqltoy.securePublicKey", "classpath:mock/aot_public.key");
		props.put("spring.sqltoy.unifyFieldsHandler", AotTestFieldsHandler.class.getName());
		// bean 名称(不含".")不按类名注册,由 Spring AOT 自行保障
		props.put("spring.sqltoy.typeHandler", "aotTestTypeHandlerBean");
		// 简化别名展开为内置实现类
		props.put("spring.sqltoy.sqlFormater", "default");
		// 不存在的类:warn 跳过而非中断 AOT 构建
		props.put("spring.sqltoy.sqlInterceptors[0]", "com.sqltoy.NotExistSqlInterceptor");
		// functionConverts:default 展开为内置函数集,构建期按运行期同语义解析注册
		props.put("spring.sqltoy.functionConverts[0]", "default");
		// 人工登记的非 @Entity resultType DTO
		props.put("spring.sqltoy.nativeReflectionClasses[0]", "org.sagacity.sqltoy.integration.aot.entity.AotTestDto");
		// VO/DTO 较多时按包批量登记
		props.put("spring.sqltoy.nativeReflectionPackages[0]", "org.sagacity.sqltoy.integration.aot.dto");
		// updateSaveFetch(EntityUpdateCallback) 用实体:构建期预生成 EntityResultSetProxy 子类
		props.put("spring.sqltoy.nativeEntityProxies[0]", "org.sagacity.sqltoy.integration.aot.entity.AotTestEntity");

		RuntimeHints hints = applyProcessor(aotLikeBeanFactory(props));

		// 实体:按 packagesToScan 扫描注册,不依赖 SqlToyContext bean 实例化
		assertTrue(reflectionRegistered(hints, "org.sagacity.sqltoy.integration.aot.entity.AotTestEntity"),
				"packagesToScan entity reflection hints missing");
		// update 2026-10-20 @Id(strategy="ulid")/@Id(generator=自定义类) 的生成器类注册
		assertTrue(reflectionRegistered(hints, "org.sagacity.sqltoy.plugins.id.impl.ULIDGenerator"),
				"ULIDGenerator reflection hints missing (@Id strategy=ulid)");
		assertTrue(reflectionRegistered(hints, "org.sagacity.sqltoy.integration.aot.entity.AotTestCustomGenerator"),
				"custom @Id generator reflection hints missing");
		assertTrue(reflectionRegistered(hints, "org.sagacity.sqltoy.integration.aot.entity.AotTestDto"),
				"nativeReflectionClasses DTO reflection hints missing");
		assertTrue(reflectionRegistered(hints, "org.sagacity.sqltoy.integration.aot.dto.AotTestOrderVO"),
				"nativeReflectionPackages VO reflection hints missing");
		assertTrue(reflectionRegistered(hints, "org.sagacity.sqltoy.integration.aot.dto.AotTestUserDTO"),
				"nativeReflectionPackages DTO reflection hints missing");
		assertTrue(
				reflectionRegistered(hints,
						"org.sagacity.sqltoy.integration.aot.entity.AotTestEntity$$SqltoyEntityProxy"),
				"nativeEntityProxies generated proxy reflection hints missing");
		// 扩展类:按类名配置 + sqlFormater 别名展开
		assertTrue(reflectionRegistered(hints, AotTestFieldsHandler.class.getName()),
				"class-name configured extension missing");
		assertTrue(reflectionRegistered(hints, "org.sagacity.sqltoy.plugins.formater.impl.DefaultSqlFormater"),
				"sqlFormater default alias expansion missing");
		// 集成类注册跟随 classpath 而非 cacheType 配置:caffeine 在本模块测试 classpath(provided),
		// 未配置 cacheType 也应注册翻译缓存管理器(支持运行期切换)
		assertTrue(reflectionRegistered(hints, "org.sagacity.sqltoy.translate.cache.impl.TranslateCaffeineManager"),
				"caffeine translate cache manager missing (marker-based registration)");
		// 不存在的拦截器类跳过,不影响其他注册
		assertFalse(reflectionRegistered(hints, "com.sqltoy.NotExistSqlInterceptor"));
		// functionConverts default 展开的内置函数集已注册
		assertTrue(reflectionRegistered(hints, "org.sagacity.sqltoy.plugins.function.impl.Trim"),
				"functionConverts default set registration missing");

		// 动态资源 pattern:目录补 /** 通配、显式文件与密钥按原路径登记
		Set<String> patterns = resourcePatterns(hints);
		assertTrue(patterns.contains("com/sqltoy/aot-test/**"), "sqlResourcesDir pattern missing: " + patterns);
		assertTrue(patterns.contains("sqltoy-ext/**"), "multi-dir split pattern missing: " + patterns);
		assertTrue(patterns.contains("com/sqltoy/explicit.sql.xml"), "sqlResources file pattern missing: " + patterns);
		assertTrue(patterns.contains("translate-test/my-translate.xml"),
				"translateConfig pattern missing: " + patterns);
		assertTrue(patterns.contains("mock/aot_private.key"), "securePrivateKey pattern missing: " + patterns);
		assertTrue(patterns.contains("mock/aot_public.key"), "securePublicKey pattern missing: " + patterns);
	}

	@Test
	void registersCascadeTargetAndItsCustomIdGenerator() {
		// 父实体在扫描包内,级联子表实体刻意放在未扫描包(...aot.cascade),仅经 @OneToMany 可达;
		// 子表反射与其 @Id 自定义生成器都须登记,否则 native 级联保存子表时按名实例化生成器失败
		Map<String, Object> props = new HashMap<>();
		props.put("spring.sqltoy.packagesToScan", "org.sagacity.sqltoy.integration.aot.entity");
		RuntimeHints hints = applyProcessor(aotLikeBeanFactory(props));

		assertTrue(reflectionRegistered(hints, "org.sagacity.sqltoy.integration.aot.entity.AotCascadeParentEntity"),
				"scanned cascade parent entity missing");
		assertTrue(reflectionRegistered(hints, "org.sagacity.sqltoy.integration.aot.cascade.AotCascadeChildEntity"),
				"cascade child entity reflection missing (unscanned package, reached via @OneToMany)");
		assertTrue(reflectionRegistered(hints, "org.sagacity.sqltoy.integration.aot.cascade.AotCascadeChildGenerator"),
				"cascade child custom @Id generator reflection missing");
	}

	@Test
	void skipsGracefullyWithoutEnvironment() {
		// starter 在 classpath 上但 sqltoy 自动配置未生效(无 environment 单例)时不得中断 AOT 构建
		RuntimeHints hints = applyProcessor(new DefaultListableBeanFactory());
		assertNotNull(hints);
	}

	@Test
	void registersJsonProvidersByClasspathMarker() {
		// JsonProvider 注册跟随 classpath marker(与 JsonProviders.CANDIDATES 一致),
		// 覆盖运行期切换与探测降级;本模块测试 classpath 无 JSON 库(core 中为 provided+optional 不传递),
		// 故按 marker 存在性双向断言
		RuntimeHints hints = applyProcessor(aotLikeBeanFactory(new HashMap<>()));
		assertProviderRegistration(hints, "com.alibaba.fastjson2.JSON",
				"org.sagacity.sqltoy.plugins.json.FastjsonJsonProvider");
		assertProviderRegistration(hints, "tools.jackson.databind.ObjectMapper",
				"org.sagacity.sqltoy.plugins.json.Jackson3JsonProvider");
		assertProviderRegistration(hints, "com.fasterxml.jackson.databind.ObjectMapper",
				"org.sagacity.sqltoy.plugins.json.Jackson2JsonProvider");
	}

	@Test
	void stripsClasspathPrefixCaseInsensitivelyLikeRuntime() {
		// core 运行期对 classpath:/classpath*:
		// 大小写不敏感(SqlResourceScanner/TranslateConfigParse/
		// FieldsRSASecureProvider 均 toLowerCase 后判别),登记剥离须同口径;
		// 此前 CLASSPATH:foo 会连前缀整串落成 pattern,真实资源在 native 镜像内缺失
		Map<String, Object> props = new HashMap<>();
		props.put("spring.sqltoy.sqlResourcesDir", "CLASSPATH:sqltoy-mixed");
		props.put("spring.sqltoy.sqlResources[0]", "ClassPath*:com/sqltoy/mixed.sql.xml");
		props.put("spring.sqltoy.translateConfig", "Classpath:translate-mixed/mixed-translate.xml");
		props.put("spring.sqltoy.securePrivateKey", "CLASSPATH:mock/mixed.key");

		RuntimeHints hints = applyProcessor(aotLikeBeanFactory(props));

		Set<String> patterns = resourcePatterns(hints);
		assertTrue(patterns.contains("sqltoy-mixed/**"), "mixed-case dir pattern missing: " + patterns);
		assertTrue(patterns.contains("com/sqltoy/mixed.sql.xml"), "mixed-case file pattern missing: " + patterns);
		assertTrue(patterns.contains("translate-mixed/mixed-translate.xml"),
				"mixed-case translate pattern missing: " + patterns);
		assertTrue(patterns.contains("mock/mixed.key"), "mixed-case key pattern missing: " + patterns);
		assertFalse(patterns.stream().anyMatch(p -> p.toLowerCase(Locale.ROOT).contains("classpath:")),
				"pattern polluted with the classpath prefix: " + patterns);
	}

	private void assertProviderRegistration(RuntimeHints hints, String markerClass, String providerClass) {
		boolean markerPresent;
		try {
			Class.forName(markerClass);
			markerPresent = true;
		} catch (Throwable e) {
			markerPresent = false;
		}
		if (markerPresent) {
			assertTrue(reflectionRegistered(hints, providerClass),
					providerClass + " should be registered (marker " + markerClass + " present)");
		} else {
			assertFalse(reflectionRegistered(hints, providerClass),
					providerClass + " should not be registered (marker " + markerClass + " absent)");
		}
	}

	/**
	 * 构造 AOT 构建期形态的 beanFactory:仅注册 environment 单例(与 refreshForAotProcessing 一致)
	 */
	private DefaultListableBeanFactory aotLikeBeanFactory(Map<String, Object> props) {
		StandardEnvironment environment = new StandardEnvironment();
		environment.getPropertySources().addFirst(new MapPropertySource("sqltoy-aot-test", props));
		DefaultListableBeanFactory beanFactory = new DefaultListableBeanFactory();
		beanFactory.registerSingleton("environment", environment);
		return beanFactory;
	}

	@Test
	void bakesNativeSqlResourceListAtBuildTime() throws Exception {
		// native 运行期不再枚举目录,改读构建期烤下的清单;清单必须是 classpath 相对名而非绝对文件路径
		Map<String, Object> props = new HashMap<>();
		props.put("spring.sqltoy.sqlResourcesDir", "classpath:aot-single");
		String content = generatedContent(props, SqlToyContextProperties.NATIVE_SQL_RESOURCES_RESOURCE);
		assertNotNull(content, "应烤出 sql 资源清单");
		assertTrue(content.contains("aot-single/single.sql.xml"), "清单须为 classpath 相对名: " + content);
		assertFalse(content.contains("//"), "清单不得出现重复分隔符: " + content);
		assertFalse(content.contains(":\\"), "清单不得含绝对文件路径: " + content);
	}

	@Test
	void bakesConcreteFileFormAsConfiguredName() throws Exception {
		Map<String, Object> props = new HashMap<>();
		props.put("spring.sqltoy.sqlResourcesDir", "classpath:aot-single/single.sql.xml");
		String content = generatedContent(props, SqlToyContextProperties.NATIVE_SQL_RESOURCES_RESOURCE);
		assertNotNull(content);
		assertTrue(content.trim().equals("aot-single/single.sql.xml"), "具体文件形态直接用配置名: " + content);
	}

	@Test
	void bakesTranslateResourceListAtBuildTime() throws Exception {
		Map<String, Object> props = new HashMap<>();
		props.put("spring.sqltoy.translateConfig", "classpath:aot-single");
		String content = generatedContent(props, SqlToyContextProperties.NATIVE_TRANSLATE_RESOURCES_RESOURCE);
		assertNotNull(content, "应烤出翻译配置资源清单");
		assertTrue(content.contains("aot-single/single.sql.xml"), "翻译清单须为 classpath 相对名: " + content);
	}

	@Test
	void bakedListKeepsRecursionForTrailingDoubleStar() throws Exception {
		// classpath:xxx/** 形态不得退化成只匹配一层:嵌套子目录的 sql 文件同样要进清单
		Map<String, Object> props = new HashMap<>();
		props.put("spring.sqltoy.sqlResourcesDir", "classpath:aot-nested/**");
		String content = generatedContent(props, SqlToyContextProperties.NATIVE_SQL_RESOURCES_RESOURCE);
		assertNotNull(content);
		assertTrue(content.contains("aot-nested/top.sql.xml"), "顶层文件应在清单内: " + content);
		assertTrue(content.contains("aot-nested/sub/deep/nested.sql.xml"), "嵌套子目录文件不得漏登记: " + content);
	}

	@Test
	void bakedListRespectsPatternSegmentsAfterWildcard() throws Exception {
		// 通配符之后的路径段必须保留:xxx/*/deep 不得被放大成 xxx/**(过度包含会载入未配置的 sql,
		// 可能触发 sqlId 重复)
		Map<String, Object> props = new HashMap<>();
		props.put("spring.sqltoy.sqlResourcesDir", "classpath:aot-nested/*/deep");
		String content = generatedContent(props, SqlToyContextProperties.NATIVE_SQL_RESOURCES_RESOURCE);
		assertNotNull(content);
		assertTrue(content.contains("aot-nested/sub/deep/nested.sql.xml"), "命中形态的文件应在清单内: " + content);
		assertFalse(content.contains("aot-nested/other/loose.sql.xml"), "不得包含通配符之后路径段不匹配的文件: " + content);
		assertFalse(content.contains("aot-nested/top.sql.xml"), "不得包含顶层文件: " + content);
	}

	private String generatedContent(Map<String, Object> props, String path) throws Exception {
		SqltoyBeanFactoryInitializationAotProcessor processor = new SqltoyBeanFactoryInitializationAotProcessor();
		BeanFactoryInitializationAotContribution contribution = processor.processAheadOfTime(aotLikeBeanFactory(props));
		InMemoryGeneratedFiles files = new InMemoryGeneratedFiles();
		contribution.applyTo(new StubGenerationContext(new RuntimeHints(), files), null);
		return files.getGeneratedFileContent(GeneratedFiles.Kind.RESOURCE, path);
	}

	private RuntimeHints applyProcessor(ConfigurableListableBeanFactory beanFactory) {
		SqltoyBeanFactoryInitializationAotProcessor processor = new SqltoyBeanFactoryInitializationAotProcessor();
		BeanFactoryInitializationAotContribution contribution = processor.processAheadOfTime(beanFactory);
		assertNotNull(contribution, "aot contribution should always be returned");
		RuntimeHints hints = new RuntimeHints();
		GeneratedFiles generatedFiles = new InMemoryGeneratedFiles();
		contribution.applyTo(new StubGenerationContext(hints, generatedFiles), null);
		return hints;
	}

	private static class StubGenerationContext implements GenerationContext {
		private final RuntimeHints hints;
		private final GeneratedFiles generatedFiles;

		StubGenerationContext(RuntimeHints hints, GeneratedFiles generatedFiles) {
			this.hints = hints;
			this.generatedFiles = generatedFiles;
		}

		@Override
		public GeneratedClasses getGeneratedClasses() {
			throw new UnsupportedOperationException("not used by sqltoy aot contribution");
		}

		// update 2026-11-29
		// 适配Boot4.2(Spring7.1):GenerationContext新增抽象方法getGeneratedResources,
		// sqltoy贡献applyTo只消费getRuntimeHints/getGeneratedFiles,与getGeneratedClasses同风格抛不支持
		@Override
		public GeneratedResources getGeneratedResources() {
			throw new UnsupportedOperationException("not used by sqltoy aot contribution");
		}

		@Override
		public GeneratedFiles getGeneratedFiles() {
			return generatedFiles;
		}

		@Override
		public RuntimeHints getRuntimeHints() {
			return hints;
		}

		@Override
		public GenerationContext withName(String name) {
			return this;
		}
	}

	@Test
	void inlineSecureKeyIsNotRegisteredAsResourcePattern() {
		// 运行期 FieldsRSASecureProvider 以 classpath: 前缀判别:带前缀读文件,其余一律当内联密钥文本。
		// 内联 base64 文本不是资源路径,登记为 pattern 轻则污染清单,重则因正则元字符(如开头的 +)断构建
		String inlinePrivate = "+MIIBVQIBADANBgkqhkiG9w0BAQEFAASC";
		String inlinePublic = "MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8A";
		Map<String, Object> props = new HashMap<>();
		props.put("spring.sqltoy.securePrivateKey", inlinePrivate);
		props.put("spring.sqltoy.securePublicKey", inlinePublic);
		Set<String> patterns = resourcePatterns(applyProcessor(aotLikeBeanFactory(props)));
		assertFalse(patterns.contains(inlinePrivate), "内联私钥不得登记为资源 pattern: " + patterns);
		assertFalse(patterns.contains(inlinePublic), "内联公钥不得登记为资源 pattern: " + patterns);

		// classpath: 形态仍按资源登记,不能因本次收窄而漏掉密钥文件
		Map<String, Object> pathProps = new HashMap<>();
		pathProps.put("spring.sqltoy.securePrivateKey", "classpath:mock/aot_private.key");
		pathProps.put("spring.sqltoy.securePublicKey", "classpath:mock/aot_public.key");
		Set<String> pathPatterns = resourcePatterns(applyProcessor(aotLikeBeanFactory(pathProps)));
		assertTrue(pathPatterns.contains("mock/aot_private.key"), "classpath: 私钥仍须登记: " + pathPatterns);
		assertTrue(pathPatterns.contains("mock/aot_public.key"), "classpath: 公钥仍须登记: " + pathPatterns);
	}

	@Test
	void singleFileSqlResourcesDirIsRegisteredAsFileNotDirectory() {
		// core SqlResourceScanner 以 .sql.xml 结尾判定单文件并原样加载;补 /** 会让 native 漏掉该文件
		Map<String, Object> props = new HashMap<>();
		props.put("spring.sqltoy.sqlResourcesDir", "classpath:com/sqltoy/single.sql.xml，classpath:com/sqltoy/aot-test");
		Set<String> patterns = resourcePatterns(applyProcessor(aotLikeBeanFactory(props)));
		assertTrue(patterns.contains("com/sqltoy/single.sql.xml"), "单文件应原样登记: " + patterns);
		assertFalse(patterns.contains("com/sqltoy/single.sql.xml/**"), "单文件不得补目录通配: " + patterns);
		assertTrue(patterns.contains("com/sqltoy/aot-test/**"), "目录形态仍须补通配: " + patterns);
	}

	@Test
	void globMetaCharactersInResourceNamesAreEscaped() {
		// GraalVM 把 ? [ ] { } 视为 glob 元字符,未转义会被判非法模式致 native 构建失败
		// (invalid glob patterns);* 是配置里有意的通配(目录 /**),须保留不转义
		Map<String, Object> props = new HashMap<>();
		props.put("spring.sqltoy.sqlResourcesDir",
				"classpath:single/x[y].sql.xml，classpath:single/brace{a}.sql.xml，classpath:single/q?name.sql.xml，classpath:sqltoy[1]");
		Set<String> patterns = resourcePatterns(applyProcessor(aotLikeBeanFactory(props)));
		assertTrue(patterns.contains("single/x\\[y\\].sql.xml"), "[] 须转义: " + patterns);
		assertTrue(patterns.contains("single/brace\\{a\\}.sql.xml"), "{} 须转义: " + patterns);
		assertTrue(patterns.contains("single/q\\?name.sql.xml"), "? 须转义: " + patterns);
		assertTrue(patterns.contains("sqltoy\\[1\\]/**"), "目录名元字符须转义且保留 /**: " + patterns);
		assertFalse(patterns.contains("single/x[y].sql.xml"), "不得留未转义形态: " + patterns);
	}

	@Test
	void registersOracleSdoReflectionClassesWhenDriverPresent() {
		// OracleSdoUtil.createHandles 对这 4 个类 Class.forName + getDeclaredConstructors,
		// 漏登记则 native 下 available=false 静默回退 setString,报 ORA-00932 而非构建期报错
		RuntimeHints hints = applyProcessor(aotLikeBeanFactory(new HashMap<>()));
		for (String name : new String[] { "oracle.sql.ArrayDescriptor", "oracle.sql.ARRAY",
				"oracle.sql.StructDescriptor", "oracle.sql.STRUCT" }) {
			assertTrue(reflectionRegistered(hints, name), "Oracle SDO 反射类未登记: " + name);
		}
		// findCtor 走 getDeclaredConstructors,仅登记类型不够,须含声明构造器访问
		assertTrue(hints.reflection().typeHints().filter(hint -> hint.getType().getName().equals("oracle.sql.ARRAY"))
				.anyMatch(hint -> hint.getMemberCategories().contains(MemberCategory.INVOKE_DECLARED_CONSTRUCTORS)),
				"SDO 类须登记声明构造器访问");
	}

	@Test
	void registersAllExtTypeDriverClassesWhenPresent() {
		// PG系同构PGobject/KBobject 5个 + mssql Geometry/Vector 3个 + OracleTypes:
		// 此前测试classpath无任何驱动jar,present()恒false,整条条件登记路径零覆盖
		RuntimeHints hints = applyProcessor(aotLikeBeanFactory(new HashMap<>()));
		for (String name : new String[] { "org.postgresql.util.PGobject", "org.opengauss.util.PGobject",
				"cn.com.vastbase.util.PGobject", "com.huawei.gaussdb.jdbc.util.PGobject", "com.kingbase8.util.KBobject",
				"com.microsoft.sqlserver.jdbc.Geometry", "microsoft.sql.Vector",
				"microsoft.sql.Vector$VectorDimensionType", "oracle.jdbc.OracleTypes" }) {
			assertTrue(reflectionRegistered(hints, name), "驱动专属扩展类型未登记: " + name);
		}
	}

	private static boolean reflectionRegistered(RuntimeHints hints, String className) {
		return hints.reflection().typeHints().map(TypeHint::getType).anyMatch(ref -> ref.getName().equals(className));
	}

	private static Set<String> resourcePatterns(RuntimeHints hints) {
		return hints.resources().resourcePatternHints().flatMap(rp -> rp.getIncludes().stream())
				.map(include -> include.getPattern()).collect(Collectors.toSet());
	}
}
