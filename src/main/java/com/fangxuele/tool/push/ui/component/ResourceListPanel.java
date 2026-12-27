package com.fangxuele.tool.push.ui.component;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableRowSorter;
import java.awt.*;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import com.fangxuele.tool.push.App;

/** Common searchable, read-only account and message list. IDs remain in the model. */
public final class ResourceListPanel {
    private final JTable table;
    private final JTextField search = new JTextField();
    private final JCheckBox onlyFavorites = new JCheckBox("仅收藏");
    private final JButton favorite = new JButton("收藏");
    private final JButton duplicate = new JButton("复制");
    private final JButton create;
    private final JButton delete;
    private final JLabel state = new JLabel("正在加载…");
    private final String itemName;
    private final java.util.function.Supplier<String> loadStoredFavorites;
    private final java.util.function.Consumer<String> saveStoredFavorites;
    private final Set<Integer> sessionFavorites = new HashSet<>();
    private boolean favoritesLoaded;
    private TableRowSorter<DefaultTableModel> sorter;
    private boolean loading;

    public ResourceListPanel(JPanel panel, JTable table, JComboBox<?> account,
                             JButton create, JButton delete, String itemName, String keyPrefix) {
        this(panel, table, account, create, delete, itemName,
                () -> App.config.getProps("classic.favorites." + keyPrefix),
                ids -> {
                    synchronized (App.config) {
                        App.config.setProps("classic.favorites." + keyPrefix, ids);
                        App.config.save();
                    }
                });
    }

    ResourceListPanel(JPanel panel, JTable table, JComboBox<?> account,
                      JButton create, JButton delete, String itemName,
                      java.util.function.Supplier<String> loadFavorites,
                      java.util.function.Consumer<String> saveFavorites) {
        this.table = table;
        this.create = create;
        this.delete = delete;
        this.itemName = itemName;
        this.loadStoredFavorites = loadFavorites;
        this.saveStoredFavorites = saveFavorites;
        panel.removeAll();
        panel.setLayout(new BorderLayout(0, 8));
        panel.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 4));
        panel.setMinimumSize(new Dimension(210, 180));
        JPanel header = new JPanel();
        header.setLayout(new BoxLayout(header, BoxLayout.Y_AXIS));
        JLabel title = new JLabel(itemName + "管理");
        title.setFont(title.getFont().deriveFont(Font.BOLD, title.getFont().getSize2D() + 2));
        title.setAlignmentX(Component.LEFT_ALIGNMENT);
        header.add(title);
        if (account != null) {
            JLabel accountLabel = new JLabel("当前账号");
            accountLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
            header.add(Box.createVerticalStrut(6));
            header.add(accountLabel);
            account.setAlignmentX(Component.LEFT_ALIGNMENT);
            account.setMaximumSize(new Dimension(Integer.MAX_VALUE, account.getPreferredSize().height));
            accountLabel.setLabelFor(account);
            header.add(account);
        }
        header.add(Box.createVerticalStrut(6));
        search.putClientProperty("JTextField.placeholderText", "搜索" + itemName + "名称");
        search.getAccessibleContext().setAccessibleName("搜索" + itemName);
        search.setToolTipText("按名称筛选，不修改原始数据");
        search.setAlignmentX(Component.LEFT_ALIGNMENT);
        search.setMaximumSize(new Dimension(Integer.MAX_VALUE, search.getPreferredSize().height));
        header.add(search);
        onlyFavorites.setAlignmentX(Component.LEFT_ALIGNMENT);
        header.add(onlyFavorites);
        panel.add(header, BorderLayout.NORTH);
        table.setFillsViewportHeight(true);
        table.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        table.setShowHorizontalLines(false);
        table.setShowVerticalLines(false);
        table.setRowHeight(36);
        table.setAutoResizeMode(JTable.AUTO_RESIZE_ALL_COLUMNS);
        panel.add(new JScrollPane(table), BorderLayout.CENTER);
        JPanel footer = new JPanel(new BorderLayout(0, 5));
        footer.add(state, BorderLayout.NORTH);
        JPanel actions = new JPanel(new GridLayout(2, 2, 5, 5));
        actions.add(create); actions.add(duplicate); actions.add(favorite); actions.add(delete);
        create.setText("新建" + itemName);
        duplicate.setToolTipText("复制为未保存的草稿，不自动保存");
        delete.setToolTipText("删除所选" + itemName + "（需确认）");
        favorite.setToolTipText("收藏或取消收藏当前选中项，仅本机记录");
        footer.add(actions, BorderLayout.CENTER);
        panel.add(footer, BorderLayout.SOUTH);
        search.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent event) { refreshFilter(); }
            @Override public void removeUpdate(DocumentEvent event) { refreshFilter(); }
            @Override public void changedUpdate(DocumentEvent event) { refreshFilter(); }
        });
        onlyFavorites.addActionListener(e -> refreshFilter());
        favorite.addActionListener(e -> {
            Integer id = selectedId();
            if (id != null) {
                setFavorite(id, !isFavorite(id));
                refreshFilter();
                table.repaint();
            }
        });
        table.getSelectionModel().addListSelectionListener(e -> updateActions());
        updateActions();
    }

    /** Retains the source identity rather than a sorted or filtered row number. */
    public void showRows(java.util.List<Object[]> rows) {
        loading = false;
        DefaultTableModel model = new DefaultTableModel(new Object[]{"名称", "ID"}, 0) {
            @Override public boolean isCellEditable(int row, int column) { return false; }
            @Override public Class<?> getColumnClass(int column) { return column == 1 ? Integer.class : String.class; }
        };
        for (Object[] row : rows) model.addRow(row);
        table.setRowSorter(null);
        table.setModel(model);
        sorter = new TableRowSorter<>(model);
        sorter.setSortable(1, false);
        table.setRowSorter(sorter);
        // Do not remove the model column: existing integration callers use cell indices.
        com.fangxuele.tool.push.util.JTableUtil.hideColumn(table, 1);
        table.setDefaultRenderer(String.class, new javax.swing.table.DefaultTableCellRenderer() {
            @Override public Component getTableCellRendererComponent(JTable t, Object value, boolean selected, boolean focus, int row, int col) {
                super.getTableCellRendererComponent(t, value, selected, focus, row, col);
                int source = t.convertRowIndexToModel(row);
                Integer id = (Integer) t.getModel().getValueAt(source, 1);
                putClientProperty("html.disable", Boolean.TRUE);
                setText((isFavorite(id) ? "★  " : "") + String.valueOf(value));
                setBorder(BorderFactory.createEmptyBorder(0, 10, 0, 4));
                return this;
            }
        });
        refreshFilter();
    }

    public void setLoading() {
        showRows(java.util.List.of());
        loading = true;
        updateActions();
    }
    public void setError(String message) {
        showRows(java.util.List.of());
        state.setText(message);
    }
    public void resetSearch() { search.setText(""); onlyFavorites.setSelected(false); refreshFilter(); }
    public JButton getDuplicateButton() { return duplicate; }
    JTextField searchField() { return search; }
    JCheckBox favoritesFilter() { return onlyFavorites; }
    JButton favoriteButton() { return favorite; }
    public void refreshFilter() {
        if (sorter == null) return;
        String query = search.getText().strip().toLowerCase(Locale.ROOT);
        sorter.setRowFilter(new RowFilter<>() {
            @Override public boolean include(Entry<? extends DefaultTableModel, ? extends Integer> entry) {
                return entry.getStringValue(0).toLowerCase(Locale.ROOT).contains(query)
                        && (!onlyFavorites.isSelected() || isFavorite((Integer) entry.getValue(1)));
            }
        });
        updateActions();
    }
    private void updateActions() {
        int selected = table.getSelectedRowCount();
        delete.setEnabled(!loading && selected > 0);
        duplicate.setEnabled(!loading && selected == 1);
        favorite.setEnabled(!loading && selected == 1);
        Integer id = selectedId();
        favorite.setText(id != null && isFavorite(id) ? "取消收藏" : "收藏");
        int count = table.getModel().getRowCount();
        int visible = table.getRowCount();
        if (loading) state.setText("正在加载…");
        else if (count == 0) state.setText("暂无" + itemName + "，点击新建");
        else if (visible == 0) state.setText("未找到匹配" + itemName);
        else state.setText(visible + " / " + count + " 个" + itemName);
    }

    public Integer selectedId() {
        int row = table.getSelectedRow();
        if (row < 0 || table.getModel().getColumnCount() < 2) return null;
        Object value = table.getModel().getValueAt(table.convertRowIndexToModel(row), 1);
        return value instanceof Integer id ? id : null;
    }
    public void selectId(Integer id) {
        if (id == null) return;
        for (int row = 0; row < table.getModel().getRowCount(); row++) {
            if (!id.equals(table.getModel().getValueAt(row, 1))) continue;
            int visible = table.convertRowIndexToView(row);
            if (visible >= 0) {
                table.setRowSelectionInterval(visible, visible);
                table.scrollRectToVisible(table.getCellRect(visible, 0, true));
            }
            break;
        }
    }
    private void loadFavorites() {
        if (favoritesLoaded) return;
        favoritesLoaded = true;
        try {
            String configured = loadStoredFavorites.get();
            if (configured != null) for (String part : configured.split(",")) {
                try { sessionFavorites.add(Integer.valueOf(part)); }
                catch (NumberFormatException ignored) { }
            }
        } catch (RuntimeException ignored) { /* favorites still usable in memory */ }
    }
    private boolean isFavorite(Integer id) {
        if (id == null) return false;
        loadFavorites();
        return sessionFavorites.contains(id);
    }
    private void setFavorite(int id, boolean value) {
        loadFavorites();
        if (value) sessionFavorites.add(id); else sessionFavorites.remove(id);
        try {
            String ids = sessionFavorites.stream().sorted().map(String::valueOf)
                    .collect(java.util.stream.Collectors.joining(","));
            saveStoredFavorites.accept(ids);
        } catch (RuntimeException failure) {
            JOptionPane.showMessageDialog(table, "收藏仅在当前会话有效：无法写入本机配置。", "收藏", JOptionPane.WARNING_MESSAGE);
        }
    }
}
