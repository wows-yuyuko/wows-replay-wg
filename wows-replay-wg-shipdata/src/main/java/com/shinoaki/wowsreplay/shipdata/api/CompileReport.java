package com.shinoaki.wowsreplay.shipdata.api;

import com.shinoaki.wowsreplay.shipdata.emit.Manifest;

import java.util.List;
import java.util.Map;

/** 一次编译的结果摘要（库 API；06 文档）。 */
public record CompileReport(String version, Manifest.Counts counts, List<String> warnings,
                            List<String> unknownModifiers, Map<String, Long> timings, long outputBytes) {
}
