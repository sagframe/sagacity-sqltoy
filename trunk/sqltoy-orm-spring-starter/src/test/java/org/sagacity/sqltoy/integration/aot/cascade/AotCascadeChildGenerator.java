package org.sagacity.sqltoy.integration.aot.cascade;

import java.util.Date;

import org.sagacity.sqltoy.plugins.id.IdGenerator;

/**
 * AOT 测试夹具:级联子表实体的自定义主键生成器,位于未被 packagesToScan 扫描的包,
 * 仅经父实体 @OneToMany 级联可达,验证其反射 hints 仍被登记
 */
public class AotCascadeChildGenerator implements IdGenerator {
	@Override
	public Object getId(String tableName, String signature, String[] relatedColumns, Object[] relatedColValue,
			Date bizDate, String idJavaType, int length, int sequenceSize) {
		return null;
	}
}