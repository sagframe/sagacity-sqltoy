package org.sagacity.sqltoy.quarkus.deployment.extension;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.sagacity.sqltoy.plugins.IUnifyFieldsHandler;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import jakarta.transaction.TransactionManager;

/**
 * @project sagacity-sqltoy
 * @description 公共字段统一赋值处理器 CDI bean:经
 *              quarkus.sqltoy.unify-fields-handler=customUnifyHandler 按 bean
 *              名称配置,保存/修改时自动填充审计字段
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
@Named("customUnifyHandler")
@ApplicationScoped
public class CustomUnifyHandler implements IUnifyFieldsHandler {

	public static final String OPERATOR = "quarkus-unify";

	@Inject
	TransactionManager transactionManager;

	/** 最近一次统一赋值时的事务状态,供测试断言写方法是否处于事务中 */
	private static final AtomicReference<Integer> LAST_TX_STATUS = new AtomicReference<>();

	public static Integer lastTransactionStatus() {
		return LAST_TX_STATUS.get();
	}

	public static void resetTransactionStatus() {
		LAST_TX_STATUS.set(null);
	}

	@Override
	public Map<String, Object> createUnifyFields() {
		recordTransactionStatus();
		HashMap<String, Object> map = new HashMap<>();
		LocalDateTime now = LocalDateTime.now();
		map.put("createBy", OPERATOR);
		map.put("createTime", now);
		map.put("updateBy", OPERATOR);
		map.put("updateTime", now);
		return map;
	}

	@Override
	public Map<String, Object> updateUnifyFields() {
		recordTransactionStatus();
		HashMap<String, Object> map = new HashMap<>();
		map.put("updateBy", OPERATOR);
		map.put("updateTime", LocalDateTime.now());
		return map;
	}

	private void recordTransactionStatus() {
		try {
			LAST_TX_STATUS.set(transactionManager.getStatus());
		} catch (Exception e) {
			LAST_TX_STATUS.set(null);
		}
	}
}
