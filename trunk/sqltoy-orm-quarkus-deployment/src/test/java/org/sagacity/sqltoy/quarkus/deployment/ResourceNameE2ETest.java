package org.sagacity.sqltoy.quarkus.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.dao.LightDao;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;

/**
 * E 组资源名端到端(Quarkus 侧):app classes 目录里的刁钻名 sql.xml 与两个"具体文件"配置形态,
 * 在 Quarkus 构建期展开 + 运行期加载的整链上均须按真实名命中。
 * <p>
 * 依赖 jar 维度的刁钻 entry 名由构建步骤单测 SqlToyResourceExpansionTest 覆盖(其在测试内自建 jar,
 * 避免引入外部制品);本类覆盖 classes 目录与具体文件两条来源。
 * 非法百分号转义名与增补平面字符名会让 GraalVM 资源收集阶段抛错致整个镜像构建失败,故仅在 JVM 侧覆盖。
 */
@QuarkusTest
public class ResourceNameE2ETest {

	/** app classes 目录下的 11 个刁钻名文件,id=rn_app_i,期望查询值=i */
	private static final int CLASSES_DIR_COUNT = 11;

	@Inject
	LightDao lightDao;

	@SuppressWarnings("rawtypes")
	private Integer valueOf(String id) {
		Map<String, Object> params = new HashMap<>();
		List<Map> rows = lightDao.find(id, params, Map.class);
		if (rows == null || rows.size() != 1) {
			return null;
		}
		return ((Number) rows.get(0).values().iterator().next()).intValue();
	}

	@Test
	public void trickyNamesInClassesDirectoryAreLoaded() {
		List<String> missed = new ArrayList<>();
		for (int i = 0; i < CLASSES_DIR_COUNT; i++) {
			Integer value = valueOf("rn_app_" + i);
			if (value == null || value != i) {
				missed.add("rn_app_" + i + "=" + value);
			}
		}
		assertEquals(List.of(), missed, "classes 目录下刁钻名资源须按真实名加载");
	}

	@Test
	public void concreteFileFormsAreLoaded() {
		assertEquals(900, valueOf("rn_single_app"), "具体文件形态(中文+空格)未加载");
		assertEquals(902, valueOf("rn_single_hash"), "具体文件形态(含 #)未加载");
	}
}