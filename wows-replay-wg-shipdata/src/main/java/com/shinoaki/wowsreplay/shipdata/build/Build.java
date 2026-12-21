package com.shinoaki.wowsreplay.shipdata.build;

import com.shinoaki.wowsreplay.shipdata.model.Ship;
import com.shinoaki.wowsreplay.shipdata.ttx.Selection;

import java.util.List;
import java.util.TreeSet;

/**
 * 一次「选配」：5 槽升级项选择 + 所选升级品 / 技能 / 信号旗 / 天赋的 key 列表 + P5 占位输入。
 *
 * <p>P3 只消费 {@code modernizations} / {@code skills} / {@code signals}；{@code talents} 不参与常驻折叠
 * （04 §4.4），{@code allTriggersMet} / {@code healthPercent} 是 P5 的占位输入（P3 忽略，只归一 null）。</p>
 *
 * <p>四个 key 列表在构造时去掉 null / 空白项、去重并按 key 排序：同一 key 重复只生效一次，输入顺序
 * 不影响结果（04 §5.4 的确定性要求）。找不到的 key 不抛错（{@link BuildEffects#resolve} 忽略）。</p>
 *
 * @param selection      5 槽选择的升级项 key；null → 全空选择（{@code new Selection(null, null, null, null, null)}）
 * @param modernizations 所选升级品 key（如 {@code PCM013_MainGun_Mod_III}）
 * @param skills         所选舰长技能 key（{@code Crew.Skills} 的 internal_name，如 {@code DefenseHp}）
 * @param signals        所选信号旗 key（如 {@code PCEF005_SM_SignalFlag}）
 * @param talents        所选传奇舰长天赋 key（P3 不折，只随 Build 传递）
 * @param allTriggersMet P5 条件技能开关占位；P3 只接受 false
 * @param healthPercent  P5 血量插值占位；null → 100（P3 忽略）
 */
public record Build(Selection selection, List<String> modernizations, List<String> skills,
                    List<String> signals, List<String> talents,
                    boolean allTriggersMet, Integer healthPercent) {

    public Build {
        selection = selection == null ? new Selection(null, null, null, null, null) : selection;
        modernizations = normalize(modernizations);
        skills = normalize(skills);
        signals = normalize(signals);
        talents = normalize(talents);
        healthPercent = healthPercent == null ? 100 : healthPercent;
    }

    /** stock：stock selection + 空 key 列表 + 条件全关 + 100% 血量（04 §5.3）。 */
    public static Build stock(Ship ship) {
        return new Build(Selection.stock(ship), List.of(), List.of(), List.of(), List.of(), false, 100);
    }

    /** null → 空；去 null / 空白、去重、按 key 排序（不可变，确定性；重复 key 只折一次）。 */
    private static List<String> normalize(List<String> keys) {
        if (keys == null || keys.isEmpty()) return List.of();
        TreeSet<String> sorted = new TreeSet<>();
        for (String key : keys) {
            if (key != null && !key.isBlank()) sorted.add(key);
        }
        return sorted.isEmpty() ? List.of() : List.copyOf(sorted);
    }
}
