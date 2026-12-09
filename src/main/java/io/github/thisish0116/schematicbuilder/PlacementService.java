package io.github.thisish0116.schematicbuilder;

import com.sk89q.worldedit.EditSession;
import com.sk89q.worldedit.WorldEdit;
import com.sk89q.worldedit.WorldEditException;
import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.extent.clipboard.Clipboard;
import com.sk89q.worldedit.function.operation.Operations;
import com.sk89q.worldedit.session.ClipboardHolder;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

/** 설치 확정(쿨타임·재검증·설치권/재료 소모·FAWE 비동기 붙여넣기)과 /sb undo(설치권·재료 반환). */
public final class PlacementService {

    private record UndoEntry(EditSession session, String schematicId, Map<Material, Integer> materials, long time) {}

    private final SchematicBuilderPlugin plugin;
    private final Map<UUID, Long> lastPlace = new HashMap<>();
    private final Set<UUID> busy = new HashSet<>();
    private final Map<UUID, UndoEntry> undo = new HashMap<>();

    public PlacementService(SchematicBuilderPlugin plugin) {
        this.plugin = plugin;
    }

    public void confirm(Player p) {
        UUID id = p.getUniqueId();
        if (busy.contains(id)) {
            plugin.send(p, "busy");
            return;
        }
        long left = lastPlace.getOrDefault(id, 0L)
                + plugin.getConfig().getLong("placement.cooldown-seconds", 3) * 1000L - System.currentTimeMillis();
        if (left > 0) {
            plugin.send(p, "cooldown", Placeholder.unparsed("seconds", String.format(Locale.ROOT, "%.1f", left / 1000.0)));
            return;
        }
        Placement pl = plugin.previews().currentPlacement(p);
        if (pl == null) {
            plugin.send(p, "need-position");
            return;
        }
        // 미리보기 결과를 믿지 않고 확정 시점에 다시 검증
        RegionValidator.Result r = plugin.validator().validate(p, pl);
        if (!r.ok()) {
            plugin.send(p, r.reasonKey(), r.placeholders());
            return;
        }
        ItemStack hand = p.getInventory().getItemInMainHand();
        String sid = pl.schematic().id();
        if (!sid.equals(plugin.vouchers().read(hand))) return;

        hand.setAmount(hand.getAmount() - 1);
        Map<Material, Integer> used = plugin.materials().take(p, pl.schematic());
        busy.add(id);
        lastPlace.put(id, System.currentTimeMillis());

        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            EditSession pasted = null;
            try {
                pasted = paste(pl);
            } catch (Exception e) {
                plugin.getLogger().log(Level.SEVERE, "붙여넣기 실패: " + sid, e);
            }
            EditSession result = pasted;
            if (!plugin.isEnabled()) return;
            Bukkit.getScheduler().runTask(plugin, () -> {
                busy.remove(id);
                if (result != null) {
                    undo.put(id, new UndoEntry(result, sid, used, System.currentTimeMillis()));
                    plugin.send(p, "placed", Placeholder.component("name", plugin.vouchers().displayName(sid)),
                            Placeholder.unparsed("seconds", String.valueOf(undoSeconds())));
                } else {
                    lastPlace.remove(id);
                    plugin.vouchers().give(p, sid, 1);
                    MaterialCost.refund(p, used);
                    plugin.send(p, "place-failed");
                }
            });
        });
    }

    public void undo(Player p) {
        UUID id = p.getUniqueId();
        UndoEntry e = undo.get(id);
        if (e == null) {
            plugin.send(p, "undo-none");
            return;
        }
        if (System.currentTimeMillis() - e.time() > undoSeconds() * 1000L) {
            undo.remove(id);
            plugin.send(p, "undo-expired");
            return;
        }
        if (busy.contains(id)) {
            plugin.send(p, "busy");
            return;
        }
        undo.remove(id);
        busy.add(id);
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            boolean ok;
            try (EditSession target = WorldEdit.getInstance().newEditSessionBuilder().world(e.session().getWorld()).build()) {
                e.session().undo(target);
                ok = true;
            } catch (Exception ex) {
                plugin.getLogger().log(Level.SEVERE, "되돌리기 실패: " + e.schematicId(), ex);
                ok = false;
            }
            boolean success = ok;
            if (!plugin.isEnabled()) return;
            Bukkit.getScheduler().runTask(plugin, () -> {
                busy.remove(id);
                if (success) {
                    plugin.vouchers().give(p, e.schematicId(), 1);
                    MaterialCost.refund(p, e.materials());
                    plugin.send(p, "undo-done");
                } else {
                    plugin.send(p, "undo-failed");
                }
            });
        });
    }

    /** 퇴장 시 기록 정리 (EditSession 히스토리 메모리 해제). */
    public void forget(UUID id) {
        undo.remove(id);
        lastPlace.remove(id);
    }

    private int undoSeconds() {
        return plugin.getConfig().getInt("placement.undo-seconds", 60);
    }

    /** 비동기 스레드에서 실행 (FAWE 는 EditSession 을 비동기로 안전하게 처리). */
    private static EditSession paste(Placement pl) throws WorldEditException {
        Clipboard cb = pl.schematic().clipboard();
        try (EditSession es = WorldEdit.getInstance().newEditSessionBuilder()
                .world(BukkitAdapter.adapt(pl.world())).build()) {
            // ponytail: 같은 스키매틱 동시 붙여넣기를 직렬화 (FAWE 압축 클립보드의 동시 읽기 안전성 보장 안 됨)
            synchronized (cb) {
                ClipboardHolder holder = new ClipboardHolder(cb);
                holder.setTransform(Placement.transform(pl.rotation()));
                Operations.complete(holder.createPaste(es)
                        .to(pl.to())
                        .ignoreAirBlocks(true)
                        .copyEntities(false)
                        .build());
            }
            return es;
        }
    }
}
