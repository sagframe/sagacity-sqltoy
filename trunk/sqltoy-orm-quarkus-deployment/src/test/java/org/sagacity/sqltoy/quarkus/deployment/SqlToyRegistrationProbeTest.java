package org.sagacity.sqltoy.quarkus.deployment;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.plugins.EntityResultSetProxy;
import org.sagacity.sqltoy.quarkus.QuarkusLettuceRedisIdGenerator;
import org.sagacity.sqltoy.quarkus.QuarkusMongoQuery;
import org.sagacity.sqltoy.quarkus.cache.QuarkusTranslateCaffeineManager;
import org.sagacity.sqltoy.quarkus.deployment.entity.AbstractBaseEntity;
import org.sagacity.sqltoy.quarkus.deployment.entity.AbstractPkEntity;
import org.sagacity.sqltoy.quarkus.deployment.entity.DeptInfo;
import org.sagacity.sqltoy.quarkus.deployment.entity.DictDetail;
import org.sagacity.sqltoy.quarkus.deployment.entity.StaffInfo;
import org.sagacity.sqltoy.quarkus.deployment.entity.StaffInfoDetail;
import org.sagacity.sqltoy.quarkus.deployment.entity.StockInfo;
import org.sagacity.sqltoy.quarkus.deployment.extension.NoopOverTimeHandler;
import org.sagacity.sqltoy.quarkus.deployment.support.InheritedIdGenerator;
import org.sagacity.sqltoy.quarkus.deployment.support.NamedIdGenerator;
import org.sagacity.sqltoy.quarkus.deployment.support.SeqIdGenerator;
import org.sagacity.sqltoy.quarkus.deployment.vo.StaffInfoVO;

import io.quarkus.test.junit.QuarkusTest;

/**
 * @project sagacity-sqltoy
 * @description native 登记结果探针断言(@QuarkusTest):测试构建步骤 SqlToyRegistrationProbe
 *              把增强期产出的 反射/资源/模式/序列化/特性/生成类登记落到临时文件,本测试逐项断言——相当于 Spring 侧对 AOT
 *              生成 元数据的校验。本机无 GraalVM/MSVC 无法编译 native 镜像,这是对"native
 *              登记是否齐备"最接近真实 构建的验证层;真实 native 编译需在具备 GraalVM 的环境执行(见文档)。
 *              <p>
 *              登记内容仅取决于应用归档与构建期配置,与测试 profile 无关,故不受多 profile 增强顺序影响。
 */
@QuarkusTest
public class SqlToyRegistrationProbeTest implements RealDbBackedTest {

	private static List<String> lines;

	@BeforeAll
	public static void readProbe() throws IOException {
		lines = SqlToyRegistrationProbe.readLines();
		assertFalse(lines.isEmpty(), "探针文件应包含登记结果");
	}

	@Test
	public void featureIsRegistered() {
		assertTrue(lines.contains("feature:sqltoy"), "sqltoy 特性应被登记");
	}

	@Test
	public void entitiesAndRelatedTypesAreRegisteredForReflection() {
		// 实体(含 @SqlToyEntity 标记的 DeptInfo),由 Jandex 自动发现
		assertFullReflection(StaffInfo.class.getName());
		assertFullReflection(StaffInfoDetail.class.getName());
		assertFullReflection(DeptInfo.class.getName());
		assertFullReflection(DictDetail.class.getName());
		assertFullReflection(StockInfo.class.getName());
		// 实体父类链:sqltoy 反射读写父类声明的字段,native 下父类同样需要登记
		assertFullReflection(AbstractBaseEntity.class.getName());
		assertFullReflection(AbstractPkEntity.class.getName());
		// 实体 @Id(generator) 引用的自定义主键生成器(运行期 Class.forName 实例化)
		assertFullReflection(SeqIdGenerator.class.getName());
		// @Id(generator) 声明在父类上:收集须沿父类链,否则 native 下漏登记
		assertFullReflection(InheritedIdGenerator.class.getName());
	}

	@Test
	public void beanFormIdGeneratorIsNotRegisteredByClassName() {
		// @bean(name) 形式由 CDI 容器保障实例化,sqltoy 不按类名登记(容器自身的登记不带 sqltoy-orm 理由)
		String byClassName = SqlToyRegistrationProbe.fullReflectionLine(NamedIdGenerator.class.getName());
		assertFalse(lines.contains(byClassName), "@bean(name) 形式不应按类名登记: " + byClassName);
	}

	@Test
	public void driverSpecificExtTypeClassesFollowTheClasspath() {
		// PostgreSQL 驱动在测试 classpath 上:jsonb/vector/geometry 等扩展类型经反射访问的驱动类应被登记
		assertFullReflection("org.postgresql.util.PGobject");
	}

	@Test
	public void builtInIdGeneratorsAreRegisteredForReflection() {
		// 6 个内置主键生成器:实体 @Id 以别名引用时运行期按类名实例化
		for (String generator : new String[] { "DefaultIdGenerator", "NanoTimeIdGenerator", "RedisIdGenerator",
				"SnowflakeIdGenerator", "ULIDGenerator", "UUIDGenerator" }) {
			assertFullReflection("org.sagacity.sqltoy.plugins.id.impl." + generator);
		}
	}

	@Test
	public void xmlModelClassesAreRegisteredForReflection() {
		// sql/翻译配置 XML 解析经反射赋值的模型类(缺失时 unpivot/tree-sort/环比等标签属性静默丢失)
		for (String model : new String[] { "org.sagacity.sqltoy.config.model.UnpivotModel",
				"org.sagacity.sqltoy.config.model.ColsChainRelativeModel",
				"org.sagacity.sqltoy.config.model.RowsChainRelativeModel",
				"org.sagacity.sqltoy.config.model.ReverseModel", "org.sagacity.sqltoy.config.model.TreeSortModel",
				"org.sagacity.sqltoy.translate.model.DefaultConfig",
				"org.sagacity.sqltoy.translate.model.TranslateConfigModel",
				"org.sagacity.sqltoy.translate.model.CheckerConfigModel" }) {
			assertFullReflection(model);
		}
	}

	@Test
	public void conditionalIntegrationClassesFollowTheClasspath() {
		// 条件集成类:lettuce / caffeine / mongodb 驱动在测试 classpath 上即登记
		assertFullReflection(QuarkusLettuceRedisIdGenerator.class.getName());
		assertFullReflection(QuarkusTranslateCaffeineManager.class.getName());
		assertFullReflection(QuarkusMongoQuery.class.getName());
	}

	@Test
	public void configuredExtensionClassesAreRegisteredForReflection() {
		// 按类名配置的扩展点(over-time-sql-handler=类名)
		assertFullReflection(NoopOverTimeHandler.class.getName());
		// native-reflection-classes 显式登记的非实体 VO
		assertFullReflection(StaffInfoVO.class.getName());
	}

	@Test
	public void lambdaSerializationMirrorIsRegistered() {
		// lambda 条件体系(lambdaQuery/lambdaUpdate)经 SerializedLambda 序列化镜像提取属性元数据
		assertSerialization("java.lang.invoke.SerializedLambda");
		assertSerialization("org.sagacity.sqltoy.lambda.toolkit.SerializedLambda");
	}

	@Test
	public void sqlAndTranslateResourcesAreRegistered() {
		// sql-resources-dir=classpath:sqltoy 在增强期展开为具体文件
		assertTrue(lines.contains("resource:sqltoy/staff.sql.xml"), "sql.xml 应登记为 native 资源");
		// 翻译配置(translate-config)同样展开登记
		assertTrue(lines.contains("resource:sqltoy-translate.xml"), "翻译配置应登记为 native 资源");
		// 约定目录模式:任何模式下均进镜像
		assertTrue(lines.contains("pattern:sqltoy-translate.xml"));
		assertTrue(lines.contains("pattern:translates/**"));
		assertTrue(lines.contains("pattern:sqltoy/**"));
	}

	@Test
	public void entityProxyIsGeneratedAtBuildTime() {
		// native-entity-proxies 配置的实体:构建期预生成代理类(主类 + auxiliary 类)
		String proxyName = EntityResultSetProxy.proxyClassName(StockInfo.class);
		assertTrue(lines.contains("generated:" + proxyName), "应在构建期生成实体代理类: " + proxyName);
		// 代理类运行期经 getDeclaredConstructor().newInstance() 实例化,须登记反射
		assertFullReflection(proxyName);
		// 未配置的实体不预生成(按需生成,避免镜像无谓膨胀)
		assertFalse(lines.contains("generated:" + EntityResultSetProxy.proxyClassName(StaffInfo.class)),
				"未配置 native-entity-proxies 的实体不应预生成代理");
	}

	@Test
	public void charsetsAreNotEnabledByDefault() {
		// sqltoy 自身不启用全部字符集;但 mssql 驱动扩展为 SQL Server varchar 码页会启用全部字符集,
		// 故按方言驱动行为断言:mssql 为 true,其余方言为 false
		boolean mssql = "mssql".equalsIgnoreCase(System.getProperty("quarkus.datasource.db-kind"));
		String expected = "charsets-all:" + mssql;
		assertTrue(lines.contains(expected), "字符集启用状态应符合方言驱动行为: " + expected);
	}

	@Test
	public void registersAllExtTypeDriverClassesWhenPresent() {
		// PG系同构PGobject/KBobject 5个 + mssql Geometry/Vector 3个 + OracleTypes:
		// 此前测试classpath除postgresql外无驱动jar,present()多为false,条件登记路径覆盖不全
		assertFullReflection("org.postgresql.util.PGobject");
		assertFullReflection("org.opengauss.util.PGobject");
		assertFullReflection("cn.com.vastbase.util.PGobject");
		assertFullReflection("com.huawei.gaussdb.jdbc.util.PGobject");
		assertFullReflection("com.kingbase8.util.KBobject");
		assertFullReflection("com.microsoft.sqlserver.jdbc.Geometry");
		assertFullReflection("microsoft.sql.Vector");
		assertFullReflection("microsoft.sql.Vector$VectorDimensionType");
		assertFullReflection("oracle.jdbc.OracleTypes");
	}

	@Test
	public void registersOracleSdoReflectionClassesWhenDriverPresent() {
		// OracleSdoUtil.createHandles 对这 4 个类 Class.forName + getDeclaredConstructors,
		// 漏登记则 native 下 available=false 静默回退 setString,报 ORA-00932 而非构建期报错
		assertFullReflection("oracle.sql.ArrayDescriptor");
		assertFullReflection("oracle.sql.ARRAY");
		assertFullReflection("oracle.sql.StructDescriptor");
		assertFullReflection("oracle.sql.STRUCT");
	}

	private void assertFullReflection(String className) {
		String expected = SqlToyRegistrationProbe.fullReflectionLine(className);
		assertTrue(lines.contains(expected), "应登记完整反射(fields/methods/constructors): " + className);
	}

	private void assertSerialization(String className) {
		// serialization() 登记:java 序列化 + 无参构造(反序列化入口),不放开字段/方法反射
		String expected = SqlToyRegistrationProbe.serializationLine(className);
		assertTrue(lines.contains(expected), "应登记 java 序列化(含无参构造): " + className);
	}
}
