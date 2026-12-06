package org.sagacity.sqltoy.quarkus.deployment;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;

import org.jboss.jandex.Index;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.quarkus.SqlToyBuildTimeConfig;
import org.sagacity.sqltoy.quarkus.deployment.cascade.QCascadeParentEntity;
import org.sagacity.sqltoy.quarkus.deployment.cascade.QHierarchyBase;
import org.sagacity.sqltoy.quarkus.deployment.cascade.QHierarchyChildBase;
import org.sagacity.sqltoy.quarkus.deployment.cascade.QHierarchyChildEntity;
import org.sagacity.sqltoy.quarkus.deployment.cascade.QHierarchyEntity;

import io.quarkus.deployment.builditem.CombinedIndexBuildItem;

/**
 * SqlToyProcessor.collectEntities 单元测试(纯 Jandex+反射,不启动 Quarkus/不依赖 DB): 父类链与级联类型的收集
 * 不能只依赖 Jandex 索引——未建索引的 jar 里经 packages-to-scan/annotated-classes 发现的实体,
 * index.getClassByName 为 null,索引路径的父类链/级联收集全部跳过;级联目标自身的父类链索引路径也从不遍历。
 * 修复前 relatedTypes 为空/缺目标父类,native 下运行期反射读写这些类型失败或继承字段静默丢失。
 */
public class SqlToyUnindexedEntityHierarchyTest {

	private static final String ANNOTATED_CLASSES = "quarkus.sqltoy.annotated-classes";

	@AfterEach
	public void clear() {
		System.clearProperty(ANNOTATED_CLASSES);
	}

	private static SqlToyEntityBuildItem collect(Class<?>... indexed) throws Exception {
		Index index = Index.of(indexed);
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
		return new SqlToyProcessor().collectEntities(combined, config);
	}

	@Test
	void unindexedEntityGetsParentChainAndCascadeTypes() throws Exception {
		// 索引里只有一个无关实体;被测实体只经 annotated-classes 发现(等同未建索引 jar 经 packages-to-scan 发现)
		System.setProperty(ANNOTATED_CLASSES, QHierarchyEntity.class.getName());
		SqlToyEntityBuildItem item = collect(QCascadeParentEntity.class);
		List<String> related = item.getRelatedTypeNames();
		assertTrue(item.getEntityClassNames().contains(QHierarchyEntity.class.getName()),
				"实体应经 annotated-classes 发现: " + item.getEntityClassNames());
		assertTrue(related.contains(QHierarchyBase.class.getName()), "父类链应收集: " + related);
		assertTrue(related.contains(QHierarchyChildEntity.class.getName()), "级联目标应收集: " + related);
		assertTrue(related.contains(QHierarchyChildBase.class.getName()), "级联目标自身的父类链应收集: " + related);
	}

	@Test
	void cascadeTargetOutsideDiscoveryGetsItsOwnParentChain() throws Exception {
		// 实体及其父类已建索引;级联目标不在索引内(也不在发现集内):目标自身的父类链索引路径从不遍历
		SqlToyEntityBuildItem item = collect(QHierarchyEntity.class, QHierarchyBase.class);
		List<String> related = item.getRelatedTypeNames();
		assertTrue(item.getEntityClassNames().contains(QHierarchyEntity.class.getName()),
				"已索引实体应被发现: " + item.getEntityClassNames());
		assertFalse(item.getEntityClassNames().contains(QHierarchyChildEntity.class.getName()),
				"未索引的级联目标不应被直接发现: " + item.getEntityClassNames());
		assertTrue(related.contains(QHierarchyChildEntity.class.getName()), "级联目标应收集: " + related);
		assertTrue(related.contains(QHierarchyChildBase.class.getName()),
				"级联目标自身的父类链应收集(索引路径遗漏,由反射兜底): " + related);
	}
}
