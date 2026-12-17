package org.sagacity.sqltoy.config;

import java.util.HashSet;
import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.Serializable;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.config.annotation.Column;
import org.sagacity.sqltoy.config.annotation.Entity;
import org.sagacity.sqltoy.config.annotation.Id;

/**
 * 主键生成器类名收集(供各框架 native/AOT 登记):运行期实体字段沿父类链解析(parseAllFields),
 * 收集逻辑须同口径,否则 @Id 定义在公共基类上的自定义生成器在 native 下漏登记。
 */
@DisplayName("AOT主键生成器类名收集")
public class EntityManagerIdGeneratorClassNamesTest {

	private static final String ID_PACKAGE = "org.sagacity.sqltoy.plugins.id.impl.";

	private static final String CUSTOM = "org.sagacity.sqltoy.config.InheritedCustomIdGenerator";

	@Entity(tableName = "ig_parent")
	public static class ParentEntity implements Serializable {
		private static final long serialVersionUID = 1L;
		@Id(generator = CUSTOM)
		@Column(name = "id")
		private String id;
	}

	public static class ChildEntity extends ParentEntity {
		@Column(name = "name")
		private String name;
	}

	public static class GrandChildEntity extends ChildEntity {
		@Column(name = "age")
		private Integer age;
	}

	@Entity(tableName = "ig_override")
	public static class OverrideChildEntity extends ParentEntity {
		@Id(generator = "uuid")
		@Column(name = "id")
		private String id;
	}

	@Entity(tableName = "ig_alias")
	public static class AliasEntity implements Serializable {
		private static final long serialVersionUID = 1L;
		@Id(generator = "snowflake", strategy = "identity")
		@Column(name = "id")
		private Long id;
	}

	@Entity(tableName = "ig_bean")
	public static class BeanGeneratorEntity implements Serializable {
		private static final long serialVersionUID = 1L;
		@Id(generator = "@bean(myGenerator)")
		@Column(name = "id")
		private String id;
	}

	@Test
	@DisplayName("@Id 定义在父类:子类实体同样收集到父类上的自定义生成器")
	public void collectsGeneratorDeclaredOnSuperclass() {
		assertEquals(new HashSet<>(Arrays.asList(CUSTOM)), EntityManager.getIdGeneratorClassNames(ChildEntity.class));
	}

	@Test
	@DisplayName("多级继承:沿父类链一直收集到声明处")
	public void walksMultiLevelHierarchy() {
		assertEquals(new HashSet<>(Arrays.asList(CUSTOM)), EntityManager.getIdGeneratorClassNames(GrandChildEntity.class));
	}

	@Test
	@DisplayName("子类重新声明 @Id:父子两侧的生成器都登记(多登记无害,漏登记才是问题)")
	public void childRedeclarationKeepsBothGenerators() {
		assertEquals(new HashSet<>(Arrays.asList(CUSTOM, ID_PACKAGE.concat("UUIDGenerator"))),
				EntityManager.getIdGeneratorClassNames(OverrideChildEntity.class));
	}

	@Test
	@DisplayName("内置别名展开为实现类;非别名策略名不登记")
	public void expandsBuiltInAlias() {
		assertEquals(new HashSet<>(Arrays.asList(ID_PACKAGE.concat("SnowflakeIdGenerator"))),
				EntityManager.getIdGeneratorClassNames(AliasEntity.class));
	}

	@Test
	@DisplayName("@bean(name) 形式由容器保障,不按类名登记")
	public void beanReferenceIsSkipped() {
		assertTrue(EntityManager.getIdGeneratorClassNames(BeanGeneratorEntity.class).isEmpty());
	}

	@Test
	@DisplayName("空入参返回空集合")
	public void nullEntityReturnsEmpty() {
		assertTrue(EntityManager.getIdGeneratorClassNames(null).isEmpty());
	}
}
