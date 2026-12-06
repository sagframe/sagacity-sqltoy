package org.sagacity.sqltoy.quarkus.deployment.support;

import java.util.Date;
import java.util.concurrent.atomic.AtomicLong;

import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.plugins.id.IdGenerator;

/**
 * @project sagacity-sqltoy
 * @description 测试用自定义主键生成器(声明在实体父类上的场景):与 SeqIdGenerator 取不同号段以便区分,
 *              验证构建期沿父类链收集 @Id(generator) 引用的生成器类、运行期沿父类链解析字段并使用该生成器
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
public class InheritedIdGenerator implements IdGenerator {

	private static final AtomicLong SEQUENCE = new AtomicLong(5000);

	private static volatile boolean initialized;

	@Override
	public void initialize(SqlToyContext sqlToyContext) {
		initialized = true;
	}

	@Override
	public Object getId(String tableName, String signature, String[] relatedColumns, Object[] relatedColValue,
			Date bizDate, String idJavaType, int length, int sequenceSize) {
		return SEQUENCE.incrementAndGet();
	}

	public static boolean isInitialized() {
		return initialized;
	}
}
