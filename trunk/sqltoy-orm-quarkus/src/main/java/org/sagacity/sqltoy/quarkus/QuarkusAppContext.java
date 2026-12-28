package org.sagacity.sqltoy.quarkus;

import java.util.LinkedHashMap;
import java.util.Map;

import org.sagacity.sqltoy.integration.AppContext;

import io.quarkus.arc.Arc;
import io.quarkus.arc.InjectableBean;
import io.quarkus.arc.InstanceHandle;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.spi.Bean;
import jakarta.enterprise.inject.spi.BeanManager;
import jakarta.inject.Inject;

/**
 * @project sagacity-sqltoy
 * @description sqltoy 对 Quarkus CDI(ArC) 的 IoC 桥接实现:
 *              <li>按名称获取:1、Quarkus 命名数据源优先(对应 sql xml 的 datasource 属性与
 *              defaultDataSource); 2、@Named 的 CDI bean(对应缓存翻译配置
 *              service="beanName" 等按 bean 名称引用的场景); 3、值为全限定类名时取该类型的容器实例(无则返回
 *              null,不自行实例化)</li>
 *              <li>按类型获取:委托 Arc 容器解析(容器内无 bean 时返回 null);按类型批量获取时逐 bean 取实例,
 *              同类型多个 bean 时各得其一</li>
 *              <li>containsBean 只做解析、不触发实例化(对齐 Spring
 *              ApplicationContext.containsBean)</li>
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
@ApplicationScoped
public class QuarkusAppContext implements AppContext {

	@Inject
	QuarkusDataSourceResolver dataSourceResolver;

	@Override
	public boolean containsBean(String beanName) {
		if (beanName == null || beanName.isBlank()) {
			return false;
		}
		// 数据源按名解析优先
		if (dataSourceResolver.getByName(beanName) != null) {
			return true;
		}
		if (Arc.container() == null) {
			return false;
		}
		// update 2026-12-05 只做解析、不触发实例化:原实现经 getBean(name) != null 判断,而
		// InstanceHandle.isAvailable()
		// 内部就是 get() != null,一次存在性探测即把 @Dependent bean 创建出来且无人销毁
		BeanManager beanManager = Arc.container().beanManager();
		// 存在性只看解析集非空,不经 resolve:同名/同类型多 bean 时 resolve 按 CDI 规范抛
		// AmbiguousResolutionException,而本方法是布尔谓词(对齐 Spring containsBean),且调用点均为
		// "containsBean 为真取 bean,否则回落"——抛异常会让回落分支永远走不到;getBeans 同样不触发实例化
		// @Named bean
		if (!beanManager.getBeans(beanName.trim()).isEmpty()) {
			return true;
		}
		// 全限定类名:该类型是否有容器实例
		Class<?> clazz = loadClassOrNull(beanName);
		return clazz != null && !beanManager.getBeans(clazz).isEmpty();
	}

	@Override
	public Object getBean(String beanName) {
		if (beanName == null || beanName.isBlank()) {
			return null;
		}
		// 数据源按名解析优先
		Object dataSource = dataSourceResolver.getByName(beanName);
		if (dataSource != null) {
			return dataSource;
		}
		if (Arc.container() == null) {
			return null;
		}
		// @Named bean(单次 get:isAvailable() 内部即 get(),先判后取会把 @Dependent bean 创建两份)
		Object named = Arc.container().instance(beanName.trim()).get();
		if (named != null) {
			return named;
		}
		// 全限定类名:取该类型的容器实例
		Class<?> clazz = loadClassOrNull(beanName);
		return clazz == null ? null : Arc.container().instance(clazz).get();
	}

	/**
	 * 按类名加载(不初始化),失败返回 null
	 */
	private static Class<?> loadClassOrNull(String className) {
		try {
			ClassLoader loader = Thread.currentThread().getContextClassLoader();
			if (loader == null) {
				loader = QuarkusAppContext.class.getClassLoader();
			}
			return Class.forName(className.trim(), false, loader);
		} catch (ClassNotFoundException e) {
			return null;
		}
	}

	@Override
	public <T> T getBean(Class<T> requiredType) {
		if (Arc.container() == null) {
			return null;
		}
		return Arc.container().instance(requiredType).get();
	}

	@Override
	@SuppressWarnings("unchecked")
	public <T> Map<String, T> getBeansOfType(Class<T> requiredType) {
		Map<String, T> result = new LinkedHashMap<>();
		if (Arc.container() == null) {
			return result;
		}
		for (Bean<?> bean : Arc.container().beanManager().getBeans(requiredType)) {
			// update 2026-12-05 按bean逐个取实例:Bean.getQualifiers()恒含@Any,原实现拿它做instance(type,
			// qualifiers)
			// 实际是类型级解析而非取该bean——同类型2个及以上bean时解析歧义,结果为空Map或同一实例重复
			if (!(bean instanceof InjectableBean<?> injectable)) {
				continue;
			}
			InstanceHandle<T> handle = Arc.container().instance((InjectableBean<T>) injectable);
			T instance = handle.get();
			if (instance != null) {
				String key = bean.getName() != null ? bean.getName() : bean.getBeanClass().getName();
				// 无名bean同类多实例(如同一类的多个producer方法)时以bean标识区分,避免键覆盖致数量失真
				if (result.containsKey(key)) {
					key = key.concat("@").concat(injectable.getIdentifier());
				}
				result.put(key, instance);
			}
		}
		return result;
	}
}
