package org.sagacity.sqltoy.dialect.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.config.model.EntityMeta;
import org.sagacity.sqltoy.model.DBProfile;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;

/**
 * insert/insertIgnore/mergeIgnore静态sql缓存键的schema维度:
 * 同JVM多context场景下实体schema状态不同(ignoreEntitySchema开关),sql文本经由
 * EntityMeta.getSchemaTable取决于schema,缓存键必须区分,否则串用先落地的sql。
 */
public class EntitySqlCacheKeySchemaDimensionTest {

	private static DBProfile newProfile() {
		return new DBProfile("jdbc:h2:mem:cachekey", "h2", DBType.H2, "H2", 2, null, null, false);
	}

	private static EntityMeta newMeta(String schema) {
		EntityMeta entityMeta = new EntityMeta();
		entityMeta.setEntityClass(String.class);
		if (schema != null) {
			entityMeta.setSchema(schema);
		}
		return entityMeta;
	}

	@Test
	public void schemaNullDiffersFromSchemaPresent() {
		String noSchemaKey = DialectExtUtils.getCacheKey(newMeta(null), "staff_info", newProfile(), null, null);
		String schemaKey = DialectExtUtils.getCacheKey(newMeta("common"), "staff_info", newProfile(), null, null);
		assertNotEquals(noSchemaKey, schemaKey);
	}

	@Test
	public void sameSchemaSameKeyAndKeyContainsSchemaToken() {
		String firstKey = DialectExtUtils.getCacheKey(newMeta("common"), "staff_info", newProfile(), null, null);
		String secondKey = DialectExtUtils.getCacheKey(newMeta("common"), "staff_info", newProfile(), null, null);
		assertEquals(firstKey, secondKey);
		assertTrue(firstKey.endsWith("|sch=common"));
		String noSchemaKey = DialectExtUtils.getCacheKey(newMeta(null), "staff_info", newProfile(), null, null);
		assertTrue(noSchemaKey.endsWith("|sch=-"));
	}

	@Test
	public void differentSchemaNamesDiffer() {
		String firstKey = DialectExtUtils.getCacheKey(newMeta("common"), "staff_info", newProfile(), null, null);
		String secondKey = DialectExtUtils.getCacheKey(newMeta("other"), "staff_info", newProfile(), null, null);
		assertNotEquals(firstKey, secondKey);
	}
}
