package org.sagacity.sqltoy.quarkus.deployment;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;

import org.jboss.jandex.Index;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.quarkus.SqlToyBuildTimeConfig;
import org.sagacity.sqltoy.quarkus.deployment.cascade.QCascadeChildEntity;
import org.sagacity.sqltoy.quarkus.deployment.cascade.QCascadeChildGenerator;
import org.sagacity.sqltoy.quarkus.deployment.cascade.QCascadeParentEntity;

import io.quarkus.deployment.builditem.CombinedIndexBuildItem;

/**
 * SqlToyProcessor.collectEntities 单元测试(纯 Jandex,不启动 Quarkus/不依赖 DB):
 * 索引中只放父实体,级联子表实体不在索引内(模拟关闭实体发现或子表未被扫描),
 * 验证子表类型经 @OneToMany 级联收集后,其 @Id 自定义生成器同样进入登记清单——
 * 修复前关联类型只登记反射、漏收集生成器,native 级联保存子表时按名实例化会失败。
 */
public class SqlToyCascadeIdGeneratorRegistrationTest {

	@Test
	void cascadeTargetCustomIdGeneratorIsCollected() throws Exception {
		// 只索引父实体:子表实体不在 Jandex 索引中,不会被实体发现直接收集
		Index index = Index.of(QCascadeParentEntity.class);
		CombinedIndexBuildItem combined = new CombinedIndexBuildItem(index, index);
		SqlToyBuildTimeConfig config = new SqlToyBuildTimeConfig() {
			@Override
			public boolean entityDiscoveryEnabled() {
				return true;
			}

			@Override
			public Optional<List<String>> nativeReflectionClasses() {
				return Optional.empty();
			}

			@Override
			public Optional<List<String>> nativeReflectionPackages() {
				return Optional.empty();
			}

			@Override
			public Optional<List<String>> nativeEntityProxies() {
				return Optional.empty();
			}
		};

		SqlToyEntityBuildItem item = new SqlToyProcessor().collectEntities(combined, config);

		// 父实体被发现;子表实体不在索引内,不应作为实体直接收集
		assertTrue(item.getEntityClassNames().contains(QCascadeParentEntity.class.getName()),
				"parent entity should be discovered: " + item.getEntityClassNames());
		assertFalse(item.getEntityClassNames().contains(QCascadeChildEntity.class.getName()),
				"child entity is not indexed, must not be discovered directly: " + item.getEntityClassNames());
		// 子表类型经级联进入关联类型清单
		assertTrue(item.getRelatedTypeNames().contains(QCascadeChildEntity.class.getName()),
				"cascade child should be collected as related type: " + item.getRelatedTypeNames());
		// 关键断言:子表自定义主键生成器随级联一并收集(修复前缺失)
		assertTrue(item.getIdGeneratorClassNames().contains(QCascadeChildGenerator.class.getName()),
				"cascade child custom @Id generator should be collected: " + item.getIdGeneratorClassNames());
	}
}