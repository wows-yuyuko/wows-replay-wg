package com.shinoaki.wowsreplay.shipdata.emit;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.util.Map;

/**
 * 展示模板（05 文档 §3.2）：{@code view.sections[].blocks[].rows[]}。
 * 分区/分块/行序完全由后端决定；stock 卡与 calc 接口返回同构 view。
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record View(List<Section> sections) {

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Section(String key, List<Block> blocks) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Block(String key, String titleKey, List<Row> rows) {
    }

    /** {@code labelKey} 是界面 i18n key（不带 {@code @}）；{@code value} 为数值或字符串。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Row(String key, String labelKey, Map<String, Object> labelArgs, Object value,
                      String format, String unit, Boolean positive) {
    }
}
