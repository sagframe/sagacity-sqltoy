package org.sagacity.sqltoy.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * ExpressionUtil.calculate / CollectionUtil.hashList / sliceColumn 热路径失败改为响亮抛错。
 */
public class HotPathFailLoudTest {

	public static class Staff {
		private final String id;
		private final String name;

		public Staff(String id, String name) {
			this.id = id;
			this.name = name;
		}

		public String getId() {
			return id;
		}

		public String getName() {
			return name;
		}
	}

	/** getter 故意抛错,用于验证反射切列/建索引失败被响亮抛出 */
	public static class BoomBean {
		public String getId() {
			throw new IllegalStateException("boom-id");
		}

		public String getName() {
			return "x";
		}
	}

	@Test
	public void expressionCalculateSuccess() {
		assertEquals("3.0", ExpressionUtil.calculate("1+2"));
		assertEquals("6.0", ExpressionUtil.calculate("2*3"));
	}

	@Test
	public void expressionCalculateFailureThrows() {
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> ExpressionUtil.calculate("1++2"));
		assertTrue(ex.getMessage().contains("sqltoy:"));
		assertTrue(ex.getMessage().contains("1++2"));
		assertNotNullCause(ex);
	}

	@Test
	public void hashListSuccessFromBeans() {
		List<Staff> rows = Arrays.asList(new Staff("u1", "Alice"), new Staff("u2", "Bob"));
		@SuppressWarnings("unchecked")
		Map<Object, Object> map = CollectionUtil.hashList(rows, "id", "name", true);
		assertEquals(2, map.size());
		assertEquals("Alice", map.get("u1"));
		assertEquals("Bob", map.get("u2"));
	}

	@Test
	public void hashListFailureOnReflectThrows() {
		List<BoomBean> rows = Collections.singletonList(new BoomBean());
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> CollectionUtil.hashList(rows, "id", "name", true));
		assertTrue(ex.getMessage().contains("hashList"));
		assertTrue(ex.getMessage().contains("id"));
		assertNotNullCause(ex);
	}

	@Test
	public void sliceColumnSuccessFromBeans() {
		List<Staff> rows = Arrays.asList(new Staff("u1", "Alice"), new Staff("u2", "Bob"), new Staff("u1", "Alice2"));
		Object[] ids = CollectionUtil.sliceColumn(rows, "id", true);
		assertEquals(2, ids.length);
		assertEquals("u1", ids[0]);
		assertEquals("u2", ids[1]);
	}

	@Test
	public void sliceColumnFailureOnReflectThrows() {
		List<BoomBean> rows = Collections.singletonList(new BoomBean());
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> CollectionUtil.sliceColumn(rows, "id", true));
		assertTrue(ex.getMessage().contains("sliceColumn"));
		assertTrue(ex.getMessage().contains("id"));
		assertNotNullCause(ex);
	}

	@Test
	public void sliceColumnEmptyInputStillReturnsNull() {
		assertNull(CollectionUtil.sliceColumn(null, "id", true));
		assertNull(CollectionUtil.sliceColumn(new ArrayList<>(), "id", true));
	}

	@Test
	public void sliceColumnMapPathUnchanged() {
		List<Map<String, Object>> rows = new ArrayList<>();
		Map<String, Object> row = new HashMap<>();
		row.put("id", 9);
		rows.add(row);
		assertEquals(9, CollectionUtil.sliceColumn(rows, "id", false)[0]);
	}

	private static void assertNotNullCause(Throwable ex) {
		assertTrue(ex.getCause() != null, "应保留原始 cause");
	}
}
