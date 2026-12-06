package org.sagacity.sqltoy.quarkus.deployment.cascade;

import org.sagacity.sqltoy.config.annotation.Column;

/**
 * AOT 测试夹具:实体的父类,声明映射字段。运行期 sqltoy 沿父类链反射读取字段,native 下父类须登记反射;
 * 单元测试中与实体一同"不放入 Jandex 索引",验证未建索引场景下父类链经反射兜底收集
 */
public class QHierarchyBase {

	@Column(name = "BASE_NAME", length = 255)
	private String baseName;

	public String getBaseName() {
		return baseName;
	}

	public void setBaseName(String baseName) {
		this.baseName = baseName;
	}
}
