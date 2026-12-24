package org.sagacity.sqltoy.dialect;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.Serializable;
import java.lang.reflect.Method;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.config.annotation.Column;
import org.sagacity.sqltoy.config.annotation.Entity;
import org.sagacity.sqltoy.config.annotation.Id;
import org.sagacity.sqltoy.config.model.EntityMeta;
import org.sagacity.sqltoy.dialect.utils.DialectUtils;
import org.sagacity.sqltoy.model.DBProfile;
import org.sagacity.sqltoy.plugins.IUnifyFieldsHandler;
import org.sagacity.sqltoy.utils.DataSourceUtils;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;

/**
 * update 2026-12-23 openGauss系(OPENGAUSS/GAUSSDB/MOGDB/STARDB)BOOLEAN字段update须
 * cast(? as boolean)定型,不能仅vastbase/hana;PG/HighGo等其它方言保持原SQL不变。
 */
public class OpenGaussBooleanUpdateTest {

	@Entity(tableName = "sqltoy_probe_bool")
	public static class BoolVO implements Serializable {
		private static final long serialVersionUID = 1L;

		@Id
		@Column(name = "ID", type = java.sql.Types.INTEGER)
		private Integer id;

		@Column(name = "FLAG", type = java.sql.Types.BOOLEAN)
		private Boolean flag;

		public Integer getId() {
			return id;
		}

		public void setId(Integer id) {
			this.id = id;
		}

		public Boolean getFlag() {
			return flag;
		}

		public void setFlag(Boolean flag) {
			this.flag = flag;
		}
	}

	private String updateSql(int dbType) throws Exception {
		DBProfile profile = new DBProfile("jdbc:opengauss://localhost:5432/postgres", "opengauss", dbType, "openGauss",
				5, null, null, false);
		EntityMeta entityMeta = new SqlToyContext().getEntityMeta(BoolVO.class);
		Method method = DialectUtils.class.getDeclaredMethod("generateUpdateSql", IUnifyFieldsHandler.class,
				DBProfile.class, EntityMeta.class, String[].class, String.class);
		method.setAccessible(true);
		return (String) method.invoke(null, null, profile, entityMeta, null, "sqltoy_probe_bool");
	}

	@Test
	public void booleanUpdateCastsForOpenGaussFamily() throws Exception {
		int[] castTargets = { DBType.OPENGAUSS, DBType.GAUSSDB, DBType.MOGDB, DBType.STARDB, DBType.VASTBASE,
				DBType.HANA };
		for (int dbType : castTargets) {
			String sql = updateSql(dbType);
			assertTrue(sql.contains("FLAG=COALESCE(cast(? as boolean),FLAG)"), "dbType=" + dbType + " sql=" + sql);
		}
		// 其它方言保持原裸?形态
		for (int dbType : new int[] { DBType.POSTGRESQL, DBType.POSTGRESQL14, DBType.HIGHGO, DBType.KINGBASE }) {
			String sql = updateSql(dbType);
			assertTrue(sql.contains("FLAG=COALESCE(?,FLAG)"), "dbType=" + dbType + " sql=" + sql);
		}
	}
}