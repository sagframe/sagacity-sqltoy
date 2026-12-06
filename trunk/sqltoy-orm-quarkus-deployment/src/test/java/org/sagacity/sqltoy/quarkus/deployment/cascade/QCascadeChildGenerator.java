package org.sagacity.sqltoy.quarkus.deployment.cascade;

import java.util.Date;

import org.sagacity.sqltoy.plugins.id.IdGenerator;

/**
 * AOT 测试夹具:级联子表实体的自定义主键生成器,仅经父实体 @OneToMany 级联可达,
 * 验证 collectEntities 对关联类型也收集其 @Id 生成器(native 登记缺口回归)
 */
public class QCascadeChildGenerator implements IdGenerator {
	@Override
	public Object getId(String tableName, String signature, String[] relatedColumns, Object[] relatedColValue,
			Date bizDate, String idJavaType, int length, int sequenceSize) {
		return null;
	}
}