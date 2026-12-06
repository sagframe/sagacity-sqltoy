package org.sagacity.sqltoy.quarkus.deployment;

import io.quarkus.test.common.QuarkusTestResource;

/**
 * @project sagacity-sqltoy
 * @description 标记接口:@QuarkusTest 类(或其父类/接口)实现后即挂载 {@link RealDbTestResource}。
 *              默认模式下为空操作(数据源取 application.properties 的 H2);mvn test -Prealdb 时整套用例落到
 *              PostgreSQL。凡是会读写数据库的 @QuarkusTest 类都应实现本接口。
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
@QuarkusTestResource(RealDbTestResource.class)
public interface RealDbBackedTest {
}
