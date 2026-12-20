package com.shinoaki.wowsreplay.shipdata.emit;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.util.Map;

/** {@code out/manifest.json}（05 文档 §2）。它是产物提交标记：读方以它描述的版本为准。 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record Manifest(
        int schema,
        String version,
        String compiledAt,
        Source source,
        Counts counts,
        Meta meta,
        List<String> warnings,
        Report report,
        Boolean partial,
        List<String> partialOnly) {

    public static final int SCHEMA = 1;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Source(String fileName, long bytes, String sha256, String modifiedAt, int pickleProtocol) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Counts(int entities, int ships, int shipFiles, int metaTables, int warnings) {
    }

    /** 各 meta 表的相对路径；未产出的表为 null（省略，前端不请求）。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Meta(String shipsIndex, String equipment, String signals, String talents,
                       String commanders, String skillGrid, String modifierMeta, String techTree) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Report(Map<String, Integer> unknownEntityTypes, List<String> unknownModifiers,
                         int stockFallbacks, int missingComponents) {
    }
}
