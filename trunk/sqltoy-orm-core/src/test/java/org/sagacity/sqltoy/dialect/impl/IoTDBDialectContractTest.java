package org.sagacity.sqltoy.dialect.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.model.LockMode;

/**
 * IoTDB 2.0 表模型方言确定性契约:
 * <ol>
 * <li>引擎不具备的语义(isUnique/getRandomResult/update族/saveOrUpdate族/delete族/
 * updateFetch/executeStore)必须首语句抛 UnsupportedOperationException,消息自解释并给出替代方案,
 * 防止静默错写;</li>
 * <li>表模型无行级锁:任意 LockMode 归一为无锁,不拼出 "for update" 坏 SQL;</li>
 * <li>查询/保存走 DefaultDialect 通用路径:继承契约不得破坏(true DB 行为由
 * IoTDBRealDbSmokeTest 在真实 IoTDB 2.0.12 上背书).</li>
 * </ol>
 */
public class IoTDBDialectContractTest {

	private static final IoTDBDialect DIALECT = new IoTDBDialect();

	@Test
	public void unsupportedOperationsThrowWithGuidance() throws Exception {
		String[] unsupported = { "isUnique", "getRandomResult", "update", "updateSaveFetch", "updateAll",
				"saveOrUpdate", "saveOrUpdateAll", "saveAllIgnoreExist", "delete", "deleteAll", "updateFetch",
				"executeStore" };
		for (String name : unsupported) {
			Method method = findMethod(name);
			assertNotNull(method, "应存在方法:" + name);
			Object[] args = new Object[method.getParameterCount()];
			for (int i = 0; i < args.length; i++) {
				Class<?> type = method.getParameterTypes()[i];
				if (type == int.class) {
					args[i] = Integer.valueOf(0);
				} else if (type == long.class) {
					args[i] = Long.valueOf(0L);
				} else if (type == boolean.class) {
					args[i] = Boolean.FALSE;
				} else {
					args[i] = null;
				}
			}
			try {
				method.invoke(DIALECT, args);
				fail(name + " 应抛 UnsupportedOperationException");
			} catch (InvocationTargetException e) {
				assertTrue(e.getCause() instanceof UnsupportedOperationException,
						name + " 应抛UnsupportedOperationException,实际:" + e.getCause());
				String message = e.getCause().getMessage();
				assertNotNull(message, name + " 异常消息不得为空");
				assertTrue(message.contains("IoTDB"), name + " 消息应说明IoTDB引擎限制:" + message);
				assertTrue(message.length() >= 15, name + " 消息应含替代方案指引:" + message);
			}
		}
	}

	@Test
	public void lockModesAreAlwaysIgnored() throws Exception {
		Method ignoreLock = IoTDBDialect.class.getDeclaredMethod("ignoreLock", LockMode.class, String.class);
		ignoreLock.setAccessible(true);
		for (LockMode mode : new LockMode[] { LockMode.UPGRADE, LockMode.UPGRADE_NOWAIT, LockMode.UPGRADE_SKIPLOCK,
				null }) {
			assertNull(ignoreLock.invoke(DIALECT, mode, "contract-test"), "锁模式必须被归一为无锁:" + mode);
		}
	}

	@Test
	public void saveOrUpdateCapabilityStaysEnabled() {
		// IoTDB 无 UPSERT,但主键为空时 saveOrUpdate 回退 save,由 save 处理主键缺项(时间为空自动填充、TAG 为空拒绝)
		assertTrue(DIALECT.supportsSaveOrUpdate(), "IoTDB saveOrUpdate 空主键须保持回退 save");
	}

	@Test
	public void queryAndSaveFamilyDelegateToDefaultDialect() {
		assertEquals(DefaultDialect.class, IoTDBDialect.class.getSuperclass(),
				"查询/保存委托DefaultDialect的继承契约不得破坏");
		for (String delegated : new String[] { "findBySql", "findPageBySql", "load", "loadAll", "save", "saveAll" }) {
			assertNotNull(findMethod(delegated), "委托方法应存在:" + delegated);
		}
	}

	private static Method findMethod(String name) {
		for (Method method : IoTDBDialect.class.getDeclaredMethods()) {
			if (method.getName().equals(name)) {
				method.setAccessible(true);
				return method;
			}
		}
		return null;
	}
}
