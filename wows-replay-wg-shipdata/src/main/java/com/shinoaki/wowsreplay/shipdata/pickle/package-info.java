/**
 * GameParams.data 专用 pickle 解码（协议 2 全集 opcode、白名单类桩、memo）。
 * <p>不复用 core 的 {@code PickleReader}（仅回放用到的子集，缺 GLOBAL/OBJ/NEWOBJ/BUILD）。
 * 设计见 docs/ship-data-pipeline/01-gameparams-decoder.md。
 */
package com.shinoaki.wowsreplay.shipdata.pickle;
