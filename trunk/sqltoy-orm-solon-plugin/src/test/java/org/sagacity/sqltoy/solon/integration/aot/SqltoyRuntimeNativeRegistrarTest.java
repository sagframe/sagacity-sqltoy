package org.sagacity.sqltoy.solon.integration.aot;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.noear.solon.aot.RuntimeNativeMetadata;
import org.noear.solon.aot.hint.ResourceHint;
import org.noear.solon.core.AppContext;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.config.annotation.Column;
import org.sagacity.sqltoy.config.annotation.Entity;
import org.sagacity.sqltoy.config.annotation.Id;
import org.sagacity.sqltoy.config.annotation.OneToMany;
import org.sagacity.sqltoy.plugins.id.IdGenerator;
import org.sagacity.sqltoy.solon.configure.SqlToyContextProperties;

/**
 * SqltoyRuntimeNativeRegistrar 单元测试:验证固定资源 pattern、按配置动态生成的资源 pattern(solon 为正则形式)、
 * 扩展类与集成类反射、实体反射的注册行为(6.0.8 GraalVM 增强,与 spring 侧 SqltoyAotHintsTest 对称)
 */
public class SqltoyRuntimeNativeRegistrarTest {

	@Entity(tableName = "sqltoy_solon_aot_test")
	public static class SolonAotTestEntity {
		@Id(strategy = "ulid")
		private String id;

		@Column(name = "USER_NAME")
		private String userName;

		public String getId() {
			return id;
		}

		public void setId(String id) {
			this.id = id;
		}

		public String getUserName() {
			return userName;
		}

		public void setUserName(String userName) {
			this.userName = userName;
		}
	}

	/** 扩展类夹具:按类名配置的扩展点只需可被 Class.forName 加载即可注册反射元数据 */
	public static class SolonAotTestHandler {
	}

	/** 非 @Entity 的普通 resultType DTO,验证 nativeReflectionClasses 人工登记 */
	public static class SolonAotTestDto {
		private String userName;

		public String getUserName() {
			return userName;
		}

		public void setUserName(String userName) {
			this.userName = userName;
		}
	}

	/** 自定义主键生成器夹具 */
	public static class SolonAotCustomGenerator implements IdGenerator {
		@Override
		public Object getId(String tableName, String signature, String[] relatedColumns, Object[] relatedColValue,
				Date bizDate, String idJavaType, int length, int sequenceSize) {
			return null;
		}
	}

	@Entity(tableName = "sqltoy_solon_aot_custom_id")
	public static class SolonAotCustomIdEntity {
		@Id(generator = "org.sagacity.sqltoy.solon.integration.aot.SqltoyRuntimeNativeRegistrarTest$SolonAotCustomGenerator")
		@Column(name = "ID")
		private String id;

		public String getId() {
			return id;
		}

		public void setId(String id) {
			this.id = id;
		}
	}

	/** 级联子表自定义主键生成器夹具:仅经父实体 @OneToMany 可达 */
	public static class SolonAotCascadeChildGenerator implements IdGenerator {
		@Override
		public Object getId(String tableName, String signature, String[] relatedColumns, Object[] relatedColValue,
				Date bizDate, String idJavaType, int length, int sequenceSize) {
			return null;
		}
	}

	@Entity(tableName = "sqltoy_solon_aot_cascade_child")
	public static class SolonAotCascadeChildEntity {
		@Id(generator = "org.sagacity.sqltoy.solon.integration.aot.SqltoyRuntimeNativeRegistrarTest$SolonAotCascadeChildGenerator")
		@Column(name = "ID")
		private String id;

		@Column(name = "PARENT_ID")
		private String parentId;

		public String getId() {
			return id;
		}

		public void setId(String id) {
			this.id = id;
		}

		public String getParentId() {
			return parentId;
		}

		public void setParentId(String parentId) {
			this.parentId = parentId;
		}
	}

	@Entity(tableName = "sqltoy_solon_aot_cascade_parent")
	public static class SolonAotCascadeParentEntity {
		@Id
		@Column(name = "ID")
		private String id;

		@OneToMany(fields = { "id" }, mappedFields = { "parentId" })
		private List<SolonAotCascadeChildEntity> children;

		public String getId() {
			return id;
		}

		public void setId(String id) {
			this.id = id;
		}

		public List<SolonAotCascadeChildEntity> getChildren() {
			return children;
		}

		public void setChildren(List<SolonAotCascadeChildEntity> children) {
			this.children = children;
		}
	}

	@Test
	void registersCascadeTargetAndItsCustomIdGenerator() {
		// 只把父实体加载进 entityManager(子表经 forCascade 解析不入 getAllEntities),
		// 子表类型与其 @Id 自定义生成器只能经 collectCascadeTypes 登记,隔离验证级联生成器收集
		AppContext context = new AppContext();
		context.wrapAndPut(SqlToyContextProperties.class, new SqlToyContextProperties());

		SqlToyContext sqlToyContext = new SqlToyContext();
		sqlToyContext.getEntityManager().getEntityMeta(sqlToyContext, SolonAotCascadeParentEntity.class);
		context.wrapAndPut(SqlToyContext.class, sqlToyContext);

		RuntimeNativeMetadata metadata = new RuntimeNativeMetadata();
		new SqltoyRuntimeNativeRegistrar().register(context, metadata);

		Set<String> reflection = metadata.getReflection().keySet();
		assertTrue(reflection.contains(SolonAotCascadeParentEntity.class.getName()),
				"cascade parent entity reflection missing: " + reflection);
		assertTrue(reflection.contains(SolonAotCascadeChildEntity.class.getName()),
				"cascade child entity reflection missing (reached only via @OneToMany): " + reflection);
		assertTrue(reflection.contains(SolonAotCascadeChildGenerator.class.getName()),
				"cascade child custom @Id generator reflection missing: " + reflection);
	}

	@Test
	void registersFixedAndConfigDrivenMetadata() {
		AppContext context = new AppContext();

		SqlToyContextProperties properties = new SqlToyContextProperties();
		// 多目录:中英文逗号、分号分隔
		properties.setSqlResourcesDir("classpath:com/sqltoy/solon-aot，classpath:sqltoy-ext");
		properties.setTranslateConfig("classpath:translate-test/my-translate.xml");
		properties.setSecurePrivateKey("classpath:mock/solon_private.key");
		properties.setUnifyFieldsHandler(SolonAotTestHandler.class.getName());
		// bean 名称(不含".")不按类名注册,由 solon aot 自行保障
		properties.setTypeHandler("solonAotTypeHandlerBean");
		// 简化别名展开为内置实现类
		properties.setSqlFormater("default");
		properties.setCacheType("caffeine");
		properties.setNativeReflectionClasses(new String[] { SolonAotTestDto.class.getName() });
		properties.setNativeReflectionPackages(
				new String[] { "org.sagacity.sqltoy.solon.integration.aot.dto" });
		properties.setNativeEntityProxies(new String[] { SolonAotTestEntity.class.getName() });
		context.wrapAndPut(SqlToyContextProperties.class, properties);

		SqlToyContext sqlToyContext = new SqlToyContext();
		// 走即用即加载路径动态注册实体(与运行期行为一致)
		sqlToyContext.getEntityManager().getEntityMeta(sqlToyContext, SolonAotTestEntity.class);
		sqlToyContext.getEntityManager().getEntityMeta(sqlToyContext, SolonAotCustomIdEntity.class);
		context.wrapAndPut(SqlToyContext.class, sqlToyContext);

		RuntimeNativeMetadata metadata = new RuntimeNativeMetadata();
		new SqltoyRuntimeNativeRegistrar().register(context, metadata);

		// 资源 pattern:固定项 + 按配置动态项(solon 为正则形式,目录补 /.*)
		Set<String> includes = metadata.getIncludes().stream().map(ResourceHint::getPattern)
				.collect(Collectors.toSet());
		assertTrue(includes.contains("sqltoy-translate.xml"), "fixed translate config pattern missing: " + includes);
		assertTrue(includes.contains("sqltoy/.*"), "fixed sqltoy dir pattern missing: " + includes);
		assertTrue(includes.contains("com/sqltoy/solon-aot/.*"),
				"dynamic sqlResourcesDir pattern missing: " + includes);
		assertTrue(includes.contains("sqltoy-ext/.*"), "multi-dir split pattern missing: " + includes);
		assertTrue(includes.contains("translate-test/my-translate\\.xml"),
				"translateConfig file pattern missing: " + includes);
		assertTrue(includes.contains("mock/solon_private\\.key"), "securePrivateKey pattern missing: " + includes);

		// 反射:实体 + 按类名扩展类 + sqlFormater 别名展开 + cacheType=caffeine 集成类 + 固定配置属性类
		Set<String> reflection = metadata.getReflection().keySet();
		assertTrue(reflection.contains(SolonAotTestEntity.class.getName()),
				"entity reflection missing: " + reflection);
		// update 2026-10-20 @Id(strategy="ulid")/@Id(generator=自定义类) 的生成器类注册
		assertTrue(reflection.contains("org.sagacity.sqltoy.plugins.id.impl.ULIDGenerator"),
				"ULIDGenerator reflection missing: " + reflection);
		assertTrue(reflection.contains(SolonAotCustomGenerator.class.getName()),
				"custom @Id generator reflection missing: " + reflection);
		assertTrue(reflection.contains(SolonAotTestDto.class.getName()),
				"nativeReflectionClasses DTO reflection missing: " + reflection);
		assertTrue(reflection.contains("org.sagacity.sqltoy.solon.integration.aot.dto.SolonAotOrderVO"),
				"nativeReflectionPackages VO reflection missing: " + reflection);
		assertTrue(reflection.contains(SolonAotTestEntity.class.getName() + "$$SqltoyEntityProxy"),
				"nativeEntityProxies generated proxy reflection missing: " + reflection);
		assertTrue(reflection.contains(SolonAotTestHandler.class.getName()),
				"class-name configured extension missing");
		assertTrue(reflection.contains("org.sagacity.sqltoy.plugins.formater.impl.DefaultSqlFormater"),
				"sqlFormater default alias expansion missing");
		assertTrue(
				reflection.contains("org.sagacity.sqltoy.solon.translate.cache.impl.SolonTranslateCacheManager"),
				"caffeine translate cache manager missing");
		assertTrue(reflection.contains(SqlToyContextProperties.class.getName()),
				"fixed properties reflection missing");
	}

	@Test
	void stripsClasspathPrefixCaseInsensitivelyLikeRuntime() {
		// core 运行期对 classpath:/classpath*: 大小写不敏感,登记剥离须同口径;
		// resource: 例外——solon 运行期(SqlToyContextBuilder 的 replaceFirst("resource:/"))
		// 本身大小写敏感,保持同口径;此前 CLASSPATH:foo 会连前缀整串落成 pattern
		AppContext context = new AppContext();

		SqlToyContextProperties properties = new SqlToyContextProperties();
		properties.setSqlResourcesDir("CLASSPATH:com/sqltoy/solon-mixed");
		properties.setSqlResources(new String[] { "Classpath*:com/sqltoy/solon-mixed.sql.xml" });
		properties.setSecurePublicKey("CLASSPATH:mock/solon_mixed.key");
		context.wrapAndPut(SqlToyContextProperties.class, properties);

		SqlToyContext sqlToyContext = new SqlToyContext();
		context.wrapAndPut(SqlToyContext.class, sqlToyContext);

		RuntimeNativeMetadata metadata = new RuntimeNativeMetadata();
		new SqltoyRuntimeNativeRegistrar().register(context, metadata);

		Set<String> includes = metadata.getIncludes().stream().map(ResourceHint::getPattern)
				.collect(Collectors.toSet());
		assertTrue(includes.contains("com/sqltoy/solon-mixed/.*"), "mixed-case dir pattern missing: " + includes);
		assertTrue(includes.contains("com/sqltoy/solon-mixed\\.sql\\.xml"), "mixed-case file pattern missing: " + includes);
		assertTrue(includes.contains("mock/solon_mixed\\.key"), "mixed-case key pattern missing: " + includes);
		assertFalse(includes.stream().anyMatch(p -> p.toLowerCase(Locale.ROOT).contains("classpath:")),
				"pattern polluted with the classpath prefix: " + includes);
	}

	@Test
	public void registersAllExtTypeDriverClassesWhenPresent() {
		// PG系同构PGobject/KBobject 5个 + mssql Geometry/Vector 3个 + OracleTypes:
		// 此前测试classpath无任何驱动jar,present()恒false,整条条件登记路径零覆盖
		AppContext context = new AppContext();
		context.wrapAndPut(SqlToyContextProperties.class, new SqlToyContextProperties());
		RuntimeNativeMetadata metadata = new RuntimeNativeMetadata();
		new SqltoyRuntimeNativeRegistrar().register(context, metadata);
		Set<String> reflection = metadata.getReflection().keySet();
		for (String name : new String[] { "org.postgresql.util.PGobject", "org.opengauss.util.PGobject",
				"cn.com.vastbase.util.PGobject", "com.huawei.gaussdb.jdbc.util.PGobject",
				"com.kingbase8.util.KBobject", "com.microsoft.sqlserver.jdbc.Geometry", "microsoft.sql.Vector",
				"microsoft.sql.Vector$VectorDimensionType", "oracle.jdbc.OracleTypes" }) {
			assertTrue(reflection.contains(name), "驱动专属扩展类型未登记: " + name);
		}
	}

	@Test
	public void registersOracleSdoReflectionClassesWhenDriverPresent() {
		// OracleSdoUtil.createHandles 对这 4 个类 Class.forName + getDeclaredConstructors,
		// 漏登记则 native 下 available=false 静默回退 setString,报 ORA-00932 而非构建期报错
		AppContext context = new AppContext();
		context.wrapAndPut(SqlToyContextProperties.class, new SqlToyContextProperties());
		RuntimeNativeMetadata metadata = new RuntimeNativeMetadata();
		new SqltoyRuntimeNativeRegistrar().register(context, metadata);
		Set<String> reflection = metadata.getReflection().keySet();
		for (String name : new String[] { "oracle.sql.ArrayDescriptor", "oracle.sql.ARRAY",
				"oracle.sql.StructDescriptor", "oracle.sql.STRUCT" }) {
			assertTrue(reflection.contains(name), "Oracle SDO 反射类未登记: " + name);
		}
	}
}
