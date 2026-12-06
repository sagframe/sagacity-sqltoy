package org.sagacity.sqltoy.quarkus;

import java.util.List;

import io.quarkus.runtime.RuntimeValue;
import io.quarkus.runtime.annotations.Recorder;

/**
 * @project sagacity-sqltoy
 * @description sqltoy 扩展 Recorder:把增强期收集的结果(实体类清单、native 用的 sql/翻译配置资源清单)
 *              带入运行期,以 {@link SqlToyBuildTimeInfo} CDI bean 的形式供 SqlToyContext 构建时使用。
 *              Recorder 方法的参数值会被序列化进运行期初始化字节码,因此只传 String 集合。
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
@Recorder
public class SqlToyRecorder {

	/**
	 * 产出构建期信息(由 deployment 模块在 RUNTIME_INIT 阶段录制为 CDI bean)
	 *
	 * @param entityClassNames           构建期发现的实体类清单
	 * @param sqlXmlResources            sql-resources-dir/sql-resources 展开后的 .sql.xml 资源清单
	 * @param translateConfigResources   缓存翻译配置文件清单
	 * @return 运行期持有的 SqlToyBuildTimeInfo
	 */
	public RuntimeValue<SqlToyBuildTimeInfo> createBuildTimeInfo(List<String> entityClassNames,
			List<String> sqlXmlResources, List<String> translateConfigResources) {
		return new RuntimeValue<>(
				new SqlToyBuildTimeInfo(entityClassNames, sqlXmlResources, translateConfigResources));
	}
}
