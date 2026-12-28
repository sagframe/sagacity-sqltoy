package org.sagacity.sqltoy.quarkus.deployment.support;

import java.util.Date;
import java.util.concurrent.atomic.AtomicLong;

import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.plugins.id.IdGenerator;

/**
 * @project sagacity-sqltoy
 * @description 测试用自定义主键生成器:sqltoy 运行期经
 *              Class.forName(class).getDeclaredConstructor() 反射实例化, 记录
 *              initialize 调用以便断言反射路径在 Quarkus 下畅通
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
public class SeqIdGenerator implements IdGenerator {

	private static final AtomicLong SEQUENCE = new AtomicLong(1000);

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
