package org.sagacity.sqltoy.dialect;

import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.dialect.impl.ClickHouseDialect;

/**
 * @author zhongxuchen
 *
 */
public class ClickHouseDialectTest {

	@Test
	public void saveOrUpdateCapabilityIsDisabled() {
		assertFalse(new ClickHouseDialect().supportsSaveOrUpdate(),
				"ClickHouse 无 UPSERT,saveOrUpdate 空主键也不能回退为 save");
	}
}
