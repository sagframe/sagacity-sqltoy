package org.sagacity.sqltoy.quarkus;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * @project sagacity-sqltoy
 * @description 构建期信息载体:由 deployment 模块的构建步骤经 Recorder 在运行期初始化阶段产出(以 CDI bean
 *              形式注入),承载增强期才能确定的三类信息——
 *              <li>entityClassNames:Jandex 索引中发现的实体类(启动期注册到 SqlToyContext)</li>
 *              <li>sqlXmlResources:sql-resources-dir / sql-resources 展开后的 .sql.xml 资源清单
 *              (native 镜像内无法枚举目录,以清单方式加载)</li>
 *              <li>translateConfigResources:缓存翻译配置目录展开后的文件清单(同上)</li>
 *              集合均为不可变视图,空配置对应空集合。
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
public final class SqlToyBuildTimeInfo {

	private final List<String> entityClassNames;

	private final List<String> sqlXmlResources;

	private final List<String> translateConfigResources;

	public SqlToyBuildTimeInfo(List<String> entityClassNames, List<String> sqlXmlResources,
			List<String> translateConfigResources) {
		this.entityClassNames = Collections.unmodifiableList(new ArrayList<>(entityClassNames));
		this.sqlXmlResources = Collections.unmodifiableList(new ArrayList<>(sqlXmlResources));
		this.translateConfigResources = Collections.unmodifiableList(new ArrayList<>(translateConfigResources));
	}

	/**
	 * @return 构建期发现的实体类全限定名(含 packages-to-scan 补充扫描;不含级联属性类型等关联类型,它们只登记反射)
	 */
	public List<String> getEntityClassNames() {
		return entityClassNames;
	}

	/**
	 * @return sql.xml 资源清单(classpath 相对路径)
	 */
	public List<String> getSqlXmlResources() {
		return sqlXmlResources;
	}

	/**
	 * @return 缓存翻译配置文件清单(classpath 相对路径)
	 */
	public List<String> getTranslateConfigResources() {
		return translateConfigResources;
	}

	/**
	 * 是否运行在 GraalVM native 镜像中(与 sqltoy core 的判定口径一致)
	 */
	public static boolean isNativeImage() {
		return System.getProperty("org.graalvm.nativeimage.imagecode") != null;
	}
}
