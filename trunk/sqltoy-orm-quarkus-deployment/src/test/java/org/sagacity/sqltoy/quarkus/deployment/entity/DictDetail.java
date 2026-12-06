package org.sagacity.sqltoy.quarkus.deployment.entity;

import java.io.Serializable;

import org.sagacity.sqltoy.config.annotation.Column;
import org.sagacity.sqltoy.config.annotation.Entity;
import org.sagacity.sqltoy.config.annotation.Id;

/**
 * @project sagacity-sqltoy
 * @description 数据字典实体(缓存翻译的数据来源);主键经 @Id(generator) 指定自定义生成器类,
 *              验证构建期对实体主键生成器类的收集与登记
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
@Entity(tableName = "sqltoy_dict_detail")
public class DictDetail implements Serializable {

	private static final long serialVersionUID = 1L;

	@Id(generator = "org.sagacity.sqltoy.quarkus.deployment.support.SeqIdGenerator")
	@Column(name = "dict_id")
	private Long dictId;

	@Column(name = "dict_type", length = 255)
	private String dictType;

	@Column(name = "dict_key", length = 255)
	private String dictKey;

	@Column(name = "dict_name", length = 255)
	private String dictName;

	@Column(name = "show_index")
	private Integer showIndex;

	public DictDetail() {
	}

	public DictDetail(String dictType, String dictKey, String dictName, Integer showIndex) {
		this.dictType = dictType;
		this.dictKey = dictKey;
		this.dictName = dictName;
		this.showIndex = showIndex;
	}

	public Long getDictId() {
		return dictId;
	}

	public void setDictId(Long dictId) {
		this.dictId = dictId;
	}

	public String getDictType() {
		return dictType;
	}

	public void setDictType(String dictType) {
		this.dictType = dictType;
	}

	public String getDictKey() {
		return dictKey;
	}

	public void setDictKey(String dictKey) {
		this.dictKey = dictKey;
	}

	public String getDictName() {
		return dictName;
	}

	public void setDictName(String dictName) {
		this.dictName = dictName;
	}

	public Integer getShowIndex() {
		return showIndex;
	}

	public void setShowIndex(Integer showIndex) {
		this.showIndex = showIndex;
	}
}
