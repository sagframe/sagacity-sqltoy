package org.sagacity.sqltoy.quarkus.deployment;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import io.quarkus.builder.item.SimpleBuildItem;

/**
 * @project sagacity-sqltoy
 * @description 增强期展开的 sqltoy 资源清单(classpath 相对路径):.sql.xml 文件与缓存翻译配置文件。
 *              JVM 模式下 sqltoy 自行扫描目录(保留 debug 模式的文件变更检测),清单仅用于两处——
 *              native 镜像的资源登记,以及 native 运行期以清单方式加载(镜像内无法枚举目录)。
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
final class SqlToyNativeResourcesBuildItem extends SimpleBuildItem {

	private final List<String> sqlXmlResources;

	private final List<String> translateConfigResources;

	SqlToyNativeResourcesBuildItem(List<String> sqlXmlResources, List<String> translateConfigResources) {
		this.sqlXmlResources = Collections.unmodifiableList(new ArrayList<>(sqlXmlResources));
		this.translateConfigResources = Collections.unmodifiableList(new ArrayList<>(translateConfigResources));
	}

	/**
	 * @return sql-resources-dir / sql-resources 展开后的 .sql.xml 资源清单(保序去重)
	 */
	List<String> getSqlXmlResources() {
		return sqlXmlResources;
	}

	/**
	 * @return translate-config(或默认位置)展开后的缓存翻译配置文件清单
	 */
	List<String> getTranslateConfigResources() {
		return translateConfigResources;
	}
}
