package io.github.thisish0116.schematicbuilder;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** 좌클릭 = 회전, 우클릭 = 위치 지정, 웅크리기+우클릭 = 설치. 슬롯 변경/퇴장/사망/월드 이동 시 미리보기 즉시 제거. */
public final class PlacementListener implements Listener {
    /** 블록 클릭 시 클라이언트가 패킷을 2개 보내 이벤트가 연달아 오는 경우를 걸러냄. */
    private static final int CLICK_DEBOUNCE_TICKS = 3;

    private final SchematicBuilderPlugin plugin;
    private final Map<UUID, Integer> lastClick = new HashMap<>();

    public PlacementListener(SchematicBuilderPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onInteract(PlayerInteractEvent e) {
        Player p = e.getPlayer();
        if (e.getAction() == Action.PHYSICAL) return;
        if (plugin.vouchers().read(p.getInventory().getItemInMainHand()) == null) return;

        e.setCancelled(true); // 블록 파괴/상호작용/오프핸드 사용 차단
        if (e.getHand() != EquipmentSlot.HAND) return;

        int now = Bukkit.getCurrentTick();
        Integer last = lastClick.put(p.getUniqueId(), now);
        if (last != null && now - last < CLICK_DEBOUNCE_TICKS) return;

        if (e.getAction().isLeftClick()) {
            plugin.previews().rotate(p);
        } else if (p.isSneaking()) {
            plugin.placement().confirm(p);
        } else {
            plugin.previews().setPosition(p);
        }
    }

    @EventHandler
    public void onHeld(PlayerItemHeldEvent e) {
        plugin.previews().clear(e.getPlayer()); // 새 슬롯이 설치권이면 다음 틱에 다시 생성
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        plugin.previews().clear(e.getPlayer());
        plugin.placement().forget(e.getPlayer().getUniqueId());
        lastClick.remove(e.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        plugin.previews().clear(e.getPlayer());
    }

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent e) {
        plugin.previews().clear(e.getPlayer());
    }
}
