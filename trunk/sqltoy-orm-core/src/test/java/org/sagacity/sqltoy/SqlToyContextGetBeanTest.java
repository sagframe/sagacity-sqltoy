package org.sagacity.sqltoy;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.config.EntityManager;
import org.sagacity.sqltoy.config.annotation.Column;
import org.sagacity.sqltoy.config.annotation.Entity;
import org.sagacity.sqltoy.config.annotation.Id;
import org.sagacity.sqltoy.integration.AppContext;
import org.sagacity.sqltoy.plugins.id.IdGenerator;

/**
 * SqlToyContext.getBean 失败打完整 cause 仍返回 null;实体 @bean 主键生成器对 null 响亮失败。
 */
public class SqlToyContextGetBeanTest {

	@Entity(tableName = "t_getbean_idgen")
	public static class BeanIdEntity {
		@Id(generator = "@bean(missingIdGenerator)")
		@Column(name = "ID")
		private String id;
	}

	@Test
	public void getBeanFailureReturnsNullWithoutThrowing() {
		SqlToyContext sqlToyContext = contextThrowing("boom-get-bean");
		assertNull(sqlToyContext.getBean("anyBean"));
		assertNull(sqlToyContext.getBean(String.class));
	}

	@Test
	public void getBeanSuccessReturnsInstance() {
		Object bean = new Object();
		SqlToyContext sqlToyContext = contextWithBean("okBean", bean);
		assertSame(bean, sqlToyContext.getBean("okBean"));
	}

	@Test
	public void beanIdGeneratorMissingThrowsWithBeanName() {
		SqlToyContext sqlToyContext = contextThrowing("container-miss");
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> new EntityManager().getEntityMeta(sqlToyContext, BeanIdEntity.class));
		assertTrue(ex.getMessage().contains("missingIdGenerator"));
		assertTrue(ex.getMessage().contains("@bean"));
	}

	@Test
	public void beanIdGeneratorWrongTypeThrows() {
		SqlToyContext sqlToyContext = contextWithBean("missingIdGenerator", "not-an-id-generator");
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> new EntityManager().getEntityMeta(sqlToyContext, BeanIdEntity.class));
		assertTrue(ex.getMessage().contains("missingIdGenerator"));
		assertTrue(ex.getMessage().contains(IdGenerator.class.getName()));
	}

	private static SqlToyContext contextThrowing(String message) {
		SqlToyContext sqlToyContext = new SqlToyContext();
		sqlToyContext.setAppContext(new AppContext() {
			@Override
			public boolean containsBean(String name) {
				return true;
			}

			@Override
			public Object getBean(String name) {
				throw new IllegalStateException(message);
			}

			@Override
			public <T> T getBean(Class<T> requiredType) {
				throw new IllegalStateException(message);
			}

			@Override
			public <T> Map<String, T> getBeansOfType(Class<T> type) {
				return new HashMap<String, T>();
			}
		});
		return sqlToyContext;
	}

	private static SqlToyContext contextWithBean(String beanName, Object bean) {
		final Map<String, Object> beans = new HashMap<String, Object>();
		beans.put(beanName, bean);
		SqlToyContext sqlToyContext = new SqlToyContext();
		sqlToyContext.setAppContext(new AppContext() {
			@Override
			public boolean containsBean(String name) {
				return beans.containsKey(name);
			}

			@Override
			public Object getBean(String name) {
				return beans.get(name);
			}

			@Override
			public <T> T getBean(Class<T> requiredType) {
				return null;
			}

			@Override
			public <T> Map<String, T> getBeansOfType(Class<T> type) {
				return new HashMap<String, T>();
			}
		});
		return sqlToyContext;
	}
}
