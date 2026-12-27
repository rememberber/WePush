package com.fangxuele.tool.push.ui.component;

import org.junit.Test;
import javax.swing.*;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.Assert.*;

public class ResourceListPanelTest {
    @Test public void searchSortSelectionAndFavoritesUseStableIds() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            AtomicReference<String> persisted = new AtomicReference<>("2");
            JTable table = new JTable();
            JButton create = new JButton(), delete = new JButton();
            ResourceListPanel panel = new ResourceListPanel(new JPanel(), table, null, create, delete,
                    "消息", persisted::get, persisted::set);
            panel.showRows(List.of(new Object[]{"Alpha", 1}, new Object[]{"Beta", 2}, new Object[]{"Gamma", 3}));
            assertEquals(3, table.getRowCount());
            assertFalse(table.getModel().isCellEditable(0, 0));
            assertFalse(delete.isEnabled());
            panel.searchField().setText("bE");
            assertEquals(1, table.getRowCount());
            table.setRowSelectionInterval(0,0);
            assertEquals(Integer.valueOf(2), panel.selectedId());
            assertTrue(delete.isEnabled());
            assertEquals("取消收藏", panel.favoriteButton().getText());
            panel.favoriteButton().doClick();
            assertEquals("", persisted.get());
            panel.resetSearch();
            panel.selectId(3);
            assertEquals(Integer.valueOf(3), panel.selectedId());
            panel.favoriteButton().doClick();
            assertEquals("3", persisted.get());
            panel.favoritesFilter().doClick();
            assertEquals(1, table.getRowCount());
            assertEquals("Gamma", table.getValueAt(0,0));
        });
    }
}
