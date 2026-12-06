package org.sagacity.sqltoy.quarkus.deployment.cascade;

import org.sagacity.sqltoy.config.annotation.Column;

/**
 * AOT 测试夹具:级联目标自身的父类,声明映射字段。级联加载时 sqltoy 反射读取该类型沿父类链声明的字段,
 * 验证级联目标不在实体发现集内时其父类链同样被收集
 */
public class QHierarchyChildBase {

	@Column(name = "CHILD_MEMO", length = 255)
	private String childMemo;

	public String getChildMemo() {
		return childMemo;
	}

	public void setChildMemo(String childMemo) {
		this.childMemo = childMemo;
	}
}
