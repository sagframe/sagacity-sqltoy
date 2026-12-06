package org.sagacity.sqltoy.quarkus.deployment;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;

import io.quarkus.builder.item.SimpleBuildItem;

/**
 * @project sagacity-sqltoy
 * @description 增强期实体收集结果:实体类清单(启动期注册到 SqlToyContext 并登记反射)、关联类型清单
 *              (实体父类与 @OneToOne/@OneToMany 级联属性类型,仅登记反射)、实体上 @Id/@BusinessId 引用的
 *              主键生成器实现类清单(运行期经 Class.forName 实例化,native 下必须登记)。
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
final class SqlToyEntityBuildItem extends SimpleBuildItem {

	private final List<String> entityClassNames;

	private final List<String> relatedTypeNames;

	private final List<String> idGeneratorClassNames;

	SqlToyEntityBuildItem(List<String> entityClassNames, List<String> relatedTypeNames,
			List<String> idGeneratorClassNames) {
		this.entityClassNames = Collections.unmodifiableList(new ArrayList<>(entityClassNames));
		this.relatedTypeNames = Collections.unmodifiableList(new ArrayList<>(relatedTypeNames));
		this.idGeneratorClassNames = Collections.unmodifiableList(new ArrayList<>(idGeneratorClassNames));
	}

	/**
	 * @return 实体类全限定名(已排序去重)
	 */
	List<String> getEntityClassNames() {
		return entityClassNames;
	}

	/**
	 * @return 实体父类与 @OneToOne/@OneToMany 属性指向的类型
	 */
	List<String> getRelatedTypeNames() {
		return relatedTypeNames;
	}

	/**
	 * @return 实体引用的主键生成器实现类全限定名
	 */
	List<String> getIdGeneratorClassNames() {
		return idGeneratorClassNames;
	}

	/**
	 * @return 全部需要反射登记的类型(实体 + 关联类型),去重保序
	 */
	LinkedHashSet<String> allReflectiveTypes() {
		LinkedHashSet<String> result = new LinkedHashSet<>(entityClassNames);
		result.addAll(relatedTypeNames);
		return result;
	}
}
