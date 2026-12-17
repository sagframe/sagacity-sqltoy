package org.sagacity.sqltoy.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.StringReader;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyConstants;
import org.sagacity.sqltoy.config.model.ParamFilterModel;
import org.sagacity.sqltoy.config.model.SqlToyConfig;
import org.w3c.dom.Document;
import org.xml.sax.InputSource;

/**
 * cache-arg XML fail-policy 解析回归:XML 属性 → ParamFilterModel 的胶水路径此前无测试覆盖,
 * 属性名/归一化/默认值一旦漏接,tighten 会静默回落 fail-fast(查询开始抛错)而全量用例仍全绿。
 */
public class CacheArgFailPolicyXmlTest {

	private static SqlToyConfig parse(String cacheArgAttrs) throws Exception {
		String xml = "<sql id=\"cacheArgFailPolicyProbe\"><filters>"
				+ "<cache-arg param=\"companyName\" cache-name=\"companyIdName\" alias-name=\"companyIds\" "
				+ cacheArgAttrs + "/></filters>"
				+ "<value><![CDATA[select * from cc_staff_company where 1=1 #[and company_name = :companyName]"
				+ " #[and company_id in (:companyIds)]]]></value></sql>";
		DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
		factory.setFeature(SqlToyConstants.XML_FETURE, false);
		Document document = factory.newDocumentBuilder().parse(new InputSource(new StringReader(xml)));
		return SqlXMLConfigParse.parseSingleSql(document.getDocumentElement(), "mysql", null);
	}

	private static String policyOf(SqlToyConfig config) {
		assertFalse(config.getFilters().isEmpty(), "cache-arg 未解析出 ParamFilterModel");
		// blankToNull==-1 时会自动在 index 0 插入 blank 过滤器,不能按下标取
		for (ParamFilterModel model : config.getFilters()) {
			if (model.getCacheName() != null) {
				return model.getCacheFailPolicy();
			}
		}
		throw new IllegalStateException("未解析出 cache-arg 对应的 ParamFilterModel");
	}

	@Test
	public void failPolicyTightenIsParsed() throws Exception {
		assertEquals(ParamFilterModel.CACHE_FAIL_POLICY_TIGHTEN, policyOf(parse("fail-policy=\"tighten\"")));
	}

	@Test
	public void failPolicyIsNormalizedFromXml() throws Exception {
		assertEquals(ParamFilterModel.CACHE_FAIL_POLICY_TIGHTEN, policyOf(parse("fail-policy=\" TIGHTEN \"")));
	}

	@Test
	public void legacyCacheFailPolicyAttributeIsAccepted() throws Exception {
		assertEquals(ParamFilterModel.CACHE_FAIL_POLICY_TIGHTEN, policyOf(parse("cache-fail-policy=\"safe\"")));
	}

	@Test
	public void absentFailPolicyDefaultsToFailFast() throws Exception {
		assertEquals(ParamFilterModel.CACHE_FAIL_POLICY_FAIL_FAST, policyOf(parse("")));
	}

	/** 无法识别的值回落 fail-fast(并 warn):绝不能静默变成 tighten。 */
	@Test
	public void unrecognizedFailPolicyFallsBackToFailFast() throws Exception {
		assertEquals(ParamFilterModel.CACHE_FAIL_POLICY_FAIL_FAST, policyOf(parse("fail-policy=\"warn\"")));
	}
}
