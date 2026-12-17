package org.sagacity.sqltoy.config;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

import java.io.InputStream;
import java.io.StringReader;

import javax.xml.XMLConstants;
import javax.xml.transform.stream.StreamSource;
import javax.xml.validation.Schema;
import javax.xml.validation.SchemaFactory;
import javax.xml.validation.Validator;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * 回归:cache-arg 的 fail-policy 与兼容属性 cache-fail-policy 都必须通过 XSD 校验,
 * 避免解析器已支持旧属性、IDE 仍标红的两套口径。
 */
public class CacheArgFailPolicyXsdTest {

	private static Schema schema;

	@BeforeAll
	public static void loadSchema() throws Exception {
		SchemaFactory factory = SchemaFactory.newInstance(XMLConstants.W3C_XML_SCHEMA_NS_URI);
		try (InputStream in = CacheArgFailPolicyXsdTest.class
				.getResourceAsStream("/META-INF/schema/sqltoy.xsd")) {
			schema = factory.newSchema(new StreamSource(in));
		}
	}

	@Test
	public void failPolicyAttributeIsSchemaValid() {
		assertValid("fail-policy");
	}

	@Test
	public void legacyCacheFailPolicyAttributeIsSchemaValid() {
		assertValid("cache-fail-policy");
	}

	private static void assertValid(String attributeName) {
		String xml = "<sqltoy xmlns=\"http://www.sagframe.com/schema/sqltoy\">"
				+ "<sql id=\"cacheArgXsdProbe\"><filters>"
				+ "<cache-arg param=\"companyName\" cache-name=\"companyIdName\" alias-name=\"companyIds\" "
				+ attributeName + "=\"tighten\"/></filters>"
				+ "<value>select 1 from dual</value></sql></sqltoy>";
		assertDoesNotThrow(() -> {
			Validator validator = schema.newValidator();
			validator.validate(new StreamSource(new StringReader(xml)));
		}, attributeName + " 应通过 XSD 校验");
	}
}
