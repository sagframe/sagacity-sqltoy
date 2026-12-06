package org.sagacity.sqltoy.quarkus.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.integration.AppContext;

import io.quarkus.arc.Unremovable;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Inject;
import jakarta.inject.Named;

/**
 * @project sagacity-sqltoy
 * @description QuarkusAppContext 桥接语义回归:1)getBeansOfType 逐 bean 取实例(修复前拿 Bean.getQualifiers()
 *              做类型级解析,同类型多个 bean 时结果失真);2)containsBean 只解析不实例化(修复前一次存在性探测
 *              即把 @Dependent bean 创建出来),getBean 单次取用只创建一个实例
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-05
 */
@QuarkusTest
public class AppContextBeansTest {

	/** getBeansOfType 的被测类型 */
	public interface Probe {
		String name();
	}

	/** containsBean 探测对象专用类型,与上面的计数断言互不干扰 */
	public interface Marker {
	}

	@ApplicationScoped
	@Named("probeAlpha")
	public static class AlphaProbe implements Probe {
		@Override
		public String name() {
			return "alpha";
		}
	}

	@ApplicationScoped
	@Named("probeBeta")
	public static class BetaProbe implements Probe {
		@Override
		public String name() {
			return "beta";
		}
	}

	public static class GammaProbe implements Probe {
		@Override
		public String name() {
			return "gamma";
		}
	}

	public static class DeltaProbe implements Probe {
		@Override
		public String name() {
			return "delta";
		}
	}

	/** 同一类型的两个无名 producer:bean 类相同且无 bean 名称,返回的 Map 键须可区分 */
	@Unremovable
	@ApplicationScoped
	public static class ProbeProducers {
		@Unremovable
		@Produces
		@ApplicationScoped
		public Probe producedGamma() {
			return new GammaProbe();
		}

		@Unremovable
		@Produces
		@ApplicationScoped
		public Probe producedDelta() {
			return new DeltaProbe();
		}
	}

	@Unremovable
	@Dependent
	@Named("probeDependent")
	public static class DependentMarker implements Marker {
		static final AtomicInteger INSTANCES = new AtomicInteger();

		public DependentMarker() {
			INSTANCES.incrementAndGet();
		}
	}

	@Inject
	SqlToyContext sqlToyContext;

	private AppContext appContext() {
		return sqlToyContext.getAppContext();
	}

	@Test
	public void getBeansOfTypeReturnsEveryBeanOfTheType() {
		Map<String, Probe> beans = appContext().getBeansOfType(Probe.class);
		assertEquals(4, beans.size(), "同类型的每个 bean 都应各得其一: " + beans.keySet());
		// 有名 bean 以 bean 名称为键
		assertEquals("alpha", beans.get("probeAlpha").name());
		assertEquals("beta", beans.get("probeBeta").name());
		// 无名 bean 同类多实例:键不相互覆盖,实例各不相同
		List<String> names = beans.values().stream().map(Probe::name).collect(Collectors.toList());
		assertEquals(4, new HashSet<>(names).size(), "不应出现同一实例重复: " + names);
		assertTrue(names.contains("gamma") && names.contains("delta"), "producer 产出的 bean 都应返回: " + names);
	}

	@Test
	public void containsBeanResolvesWithoutInstantiation() {
		AppContext appContext = appContext();
		int before = DependentMarker.INSTANCES.get();
		assertTrue(appContext.containsBean("probeDependent"), "容器内的 bean 应判定为存在");
		assertEquals(before, DependentMarker.INSTANCES.get(), "containsBean 只应解析,不得实例化 bean");
		assertTrue(appContext.containsBean("probeAlpha"));
		assertFalse(appContext.containsBean("probeMissing"), "容器外的名称应判定为不存在");
		// 单次取用只创建一个 @Dependent 实例(修复前 isAvailable() 内部即 get(),先判后取会创建两份)
		assertTrue(appContext.getBean("probeDependent") instanceof Marker);
		assertEquals(before + 1, DependentMarker.INSTANCES.get(), "getBean 单次取用只应创建一个实例");
		// 按类型批量获取不应把专用类型的计数牵连进来
		Set<String> markerKeys = appContext.getBeansOfType(Marker.class).keySet();
		assertEquals(1, markerKeys.size(), "其它类型不受影响: " + markerKeys);
	}

	@Test
	public void containsBeanIsTotalPredicateUnderAmbiguousType() {
		// Probe 类型容器内有 4 个 bean(两个 @Named + 两个 producer),BeanManager.resolve 按 CDI 规范
		// 抛 AmbiguousResolutionException;containsBean 是布尔谓词,须给出存在性而非抛异常
		assertTrue(appContext().containsBean(Probe.class.getName()), "同类型多 bean 时仍应判定为存在");
	}
}
