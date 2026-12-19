package org.sagacity.sqltoy.dialect;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.dialect.impl.ClickHouseDialect;

/**
 * @author zhongxuchen
 *
 */
public class ClickHouseDialectTest {

	@Test
	public void saveOrUpdateCapabilityStaysEnabled() {
		// ClickHouse 无 UPSERT,但主键为空时 saveOrUpdate 回退 save 属历史行为,方言不得声明为不支持
		assertTrue(new ClickHouseDialect().supportsSaveOrUpdate(),
				"ClickHouse saveOrUpdate 空主键须保持回退 save 的历史行为");
	}

	@Test
	public void emptyPrimaryKeyOnSaveIsRejected() {
		// ClickHouse 不校验主键约束,主键为空会静默写入空主键记录,保存前必须拒绝
		assertTrue(new ClickHouseDialect().rejectEmptyPKOnSave(), "ClickHouse 保存时主键为空须拒绝执行");
	}
}
