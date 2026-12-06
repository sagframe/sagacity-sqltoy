package org.sagacity.sqltoy.quarkus.deployment.support;

import java.util.Date;
import java.util.concurrent.atomic.AtomicLong;

import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.plugins.id.IdGenerator;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Named;

/**
 * @project sagacity-sqltoy
 * @description 测试用容器托管主键生成器:实体以 @Id(generator="@bean(namedIdGenerator)") 引用,
 *              sqltoy 应经 AppContext 按 bean 名称复用容器实例(而非反射新建),从而保留容器注入能力
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
@Named("namedIdGenerator")
@ApplicationScoped
public class NamedIdGenerator implements IdGenerator {

	private final AtomicLong sequence = new AtomicLong(9000);

	private final AtomicLong calls = new AtomicLong();

	@Override
	public void initialize(SqlToyContext sqlToyContext) {
		// @bean 形式由容器管理生命周期,sqltoy 不再调用 initialize
	}

	@Override
	public Object getId(String tableName, String signature, String[] relatedColumns, Object[] relatedColValue,
			Date bizDate, String idJavaType, int length, int sequenceSize) {
		calls.incrementAndGet();
		return sequence.incrementAndGet();
	}

	/**
	 * @return 本容器实例被调用产生主键的次数
	 */
	public long calls() {
		return calls.get();
	}
}
