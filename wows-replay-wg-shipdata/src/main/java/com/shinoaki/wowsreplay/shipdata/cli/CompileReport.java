package com.shinoaki.wowsreplay.shipdata.cli;

import com.shinoaki.wowsreplay.shipdata.emit.Manifest;

import java.util.List;
import java.util.Map;

/** 一次编译的结果摘要（06 文档 §3）。 */
public record CompileReport(String version, Manifest.Counts counts, List<String> warnings,
                            List<String> unknownModifiers, Map<String, Long> timings, long outputBytes) {
}
