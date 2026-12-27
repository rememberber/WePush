package com.fangxuele.tool.push.ui.form;

import com.fangxuele.tool.push.App;
import com.fangxuele.tool.push.dao.TAccountMapper;
import com.fangxuele.tool.push.dao.TPeopleMapper;
import com.fangxuele.tool.push.domain.TAccount;
import com.fangxuele.tool.push.domain.TPeople;
import com.fangxuele.tool.push.util.JTableUtil;
import com.fangxuele.tool.push.util.MybatisUtil;
import com.fangxuele.tool.push.util.UiThreadUtil;
import com.formdev.flatlaf.extras.FlatSVGIcon;
import com.google.common.collect.Maps;
import com.intellij.uiDesigner.core.GridConstraints;
import com.intellij.uiDesigner.core.GridLayoutManager;
import com.intellij.uiDesigner.core.Spacer;
import lombok.Getter;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * <pre>
 * AccountManageForm
 * </pre>
 *
 * @author <a href="https://github.com/rememberber">RememBerBer</a>
 * @since 2021/3/10.
 */
@Getter
public class PeopleManageForm {

    private JPanel peopleManagePanel;
    private JTable peopleListTable;
    private JButton deleteButton;
    private JButton createPeopleButton;
    private JComboBox accountComboBox;
    private final JTextField audienceFilter=new JTextField();
    private final JLabel audienceHint=new JLabel("请先选择账号");
    private javax.swing.table.TableRowSorter<DefaultTableModel> audienceSorter;

    private static PeopleManageForm peopleManageForm;

    public static Map<String, Integer> accountMap;

    private static TAccountMapper accountMapper = MybatisUtil.getSqlSession().getMapper(TAccountMapper.class);
    private static TPeopleMapper peopleMapper = MybatisUtil.getSqlSession().getMapper(TPeopleMapper.class);

    private static final AtomicInteger accountComboLoadSeq = new AtomicInteger(0);

    private static final AtomicInteger peopleListLoadSeq = new AtomicInteger(0);

    private PeopleManageForm() {
        peopleManagePanel.remove(accountComboBox);
        JPanel header=new JPanel(new GridLayout(0,1,0,4));
        JLabel title=new JLabel("人群管理");
        title.setFont(title.getFont().deriveFont(Font.BOLD));
        header.add(title);header.add(new JLabel("所属账号"));header.add(accountComboBox);
        audienceFilter.putClientProperty("JTextField.placeholderText","搜索人群名称");
        audienceFilter.setToolTipText("按人群名称筛选当前账号");
        header.add(audienceFilter);header.add(audienceHint);
        peopleManagePanel.add(header,new GridConstraints(0,0,1,1,GridConstraints.ANCHOR_WEST,GridConstraints.FILL_HORIZONTAL,GridConstraints.SIZEPOLICY_CAN_GROW,GridConstraints.SIZEPOLICY_FIXED,null,null,null,0,false));
        audienceFilter.getDocument().addDocumentListener(new javax.swing.event.DocumentListener(){
            public void insertUpdate(javax.swing.event.DocumentEvent e){filterAudiences();}
            public void removeUpdate(javax.swing.event.DocumentEvent e){filterAudiences();}
            public void changedUpdate(javax.swing.event.DocumentEvent e){filterAudiences();}
        });
        deleteButton.setEnabled(false);createPeopleButton.setEnabled(false);audienceFilter.setEnabled(false);
        peopleListTable.getSelectionModel().addListSelectionListener(e->{
            if(e.getValueIsAdjusting()||!peopleListTable.isEnabled())return;
            deleteButton.setEnabled(peopleListTable.getSelectedRowCount()>0);
            int row=peopleListTable.getSelectedRow();
            if(row<0){PeopleEditForm.clearAll();return;}
            Integer id=(Integer)peopleListTable.getModel().getValueAt(peopleListTable.convertRowIndexToModel(row),1);
            if(!java.util.Objects.equals(id,com.fangxuele.tool.push.ui.listener.PeopleManageListener.selectedPeopleId)){
                com.fangxuele.tool.push.ui.listener.PeopleManageListener.selectedPeopleId=id;
                PeopleEditForm.initDataTable(id);
            }
        });
    }
    private void filterAudiences(){
        if(audienceSorter==null)return;
        String term=audienceFilter.getText().trim();
        audienceSorter.setRowFilter(term.isEmpty()?null:RowFilter.regexFilter("(?i)"+java.util.regex.Pattern.quote(term),0));
        int size=peopleListTable.getRowCount();
        audienceHint.setText(size==0?(term.isEmpty()?"暂无人群，点击新建":"没有匹配的人群"):"共 "+size+" 个人群");
        if(peopleListTable.getSelectedRow()<0){deleteButton.setEnabled(false);PeopleEditForm.clearAll();}
    }

    public static PeopleManageForm getInstance() {
        if (peopleManageForm == null) {
            peopleManageForm = new PeopleManageForm();
        }
        return peopleManageForm;
    }

    /**
     * 初始化消息列表
     */
    public static void init() {
        peopleManageForm = getInstance();
        peopleManageForm.getDeleteButton().setIcon(new FlatSVGIcon("icon/remove.svg"));
        peopleManageForm.getCreatePeopleButton().setIcon(new FlatSVGIcon("icon/add.svg"));

        initAccountComboBox();
    }

    private static void initAccountComboBox() {
        int msgType = App.config.getMsgType();
        final int loadSeq = accountComboLoadSeq.incrementAndGet();
        Object previous=peopleManageForm.getAccountComboBox().getSelectedItem();
        peopleManageForm.getAccountComboBox().setEnabled(false);
        peopleManageForm.getCreatePeopleButton().setEnabled(false);
        peopleManageForm.audienceHint.setText("正在读取账号…");peopleManageForm.audienceFilter.setEnabled(false);
        PeopleEditForm.clearAll();
        peopleManageForm.getPeopleListTable().clearSelection();
        UiThreadUtil.runOffUi(() -> {
            List<TAccount> tAccountList = accountMapper.selectByMsgType(msgType);
            UiThreadUtil.runOnUi(() -> {
                if (loadSeq != accountComboLoadSeq.get()) {
                    return;
                }
                accountMap = Maps.newHashMap();
                peopleManageForm.getAccountComboBox().removeAllItems();
                for (TAccount tAccount : tAccountList) {
                    String accountName = tAccount.getAccountName();
                    accountMap.put(accountName, tAccount.getId());
                    peopleManageForm.getAccountComboBox().addItem(accountName);
                }
                if(previous!=null&&accountMap.containsKey(previous))peopleManageForm.getAccountComboBox().setSelectedItem(previous);
                peopleManageForm.getAccountComboBox().setEnabled(true);
                peopleManageForm.getCreatePeopleButton().setEnabled(!accountMap.isEmpty());
                peopleManageForm.audienceFilter.setEnabled(!accountMap.isEmpty());
                initPeopleList();
            });
        });
    }

    public static void initPeopleList() {
        int msgType = App.config.getMsgType();
        String selectedAccountName = (String) peopleManageForm.getAccountComboBox().getSelectedItem();
        Integer selectedAccountId = accountMap == null ? null : accountMap.get(selectedAccountName);
        final int loadSeq = peopleListLoadSeq.incrementAndGet();
        PeopleEditForm.clearAll();
        peopleManageForm.getPeopleListTable().setEnabled(false);
        peopleManageForm.getDeleteButton().setEnabled(false);
        peopleManageForm.audienceHint.setText("正在读取人群…");

        UiThreadUtil.runOffUi(() -> {
            List<TPeople> tPeopleList = selectedAccountId==null?List.of():peopleMapper.selectByMsgTypeAndAccountId(String.valueOf(msgType), selectedAccountId);
            List<Object[]> rows = new ArrayList<>(tPeopleList.size());
            for (TPeople tPeople : tPeopleList) {
                rows.add(new Object[]{tPeople.getPeopleName(), tPeople.getId()});
            }
            UiThreadUtil.runOnUi(() -> {
                if (loadSeq != peopleListLoadSeq.get()) {
                    return;
                }
                String[] headerNames = {"人群名称", "id"};
                DefaultTableModel model = new DefaultTableModel(null, headerNames) { @Override public boolean isCellEditable(int row,int col){return false;} };
                peopleManageForm.getPeopleListTable().setModel(model);
                JTableUtil.hideTableHeader(peopleManageForm.getPeopleListTable());
                for (Object[] row : rows) {
                    model.addRow(row);
                }
                JTableUtil.hideColumn(peopleManageForm.getPeopleListTable(), 1);
                peopleManageForm.audienceSorter=new javax.swing.table.TableRowSorter<>(model);
                peopleManageForm.getPeopleListTable().setRowSorter(peopleManageForm.audienceSorter);
                peopleManageForm.getPeopleListTable().setEnabled(true);
                peopleManageForm.filterAudiences();
                if(selectedAccountId==null)peopleManageForm.audienceHint.setText("暂无账号，请先创建账号");
                peopleManageForm.getDeleteButton().setEnabled(false);
            });
        });
    }

    {
// GUI initializer generated by IntelliJ IDEA GUI Designer
// >>> IMPORTANT!! <<<
// DO NOT EDIT OR ADD ANY CODE HERE!
        $$$setupUI$$$();
    }

    /**
     * Method generated by IntelliJ IDEA GUI Designer
     * >>> IMPORTANT!! <<<
     * DO NOT edit this method OR call it in your code!
     *
     * @noinspection ALL
     */
    private void $$$setupUI$$$() {
        final JPanel panel1 = new JPanel();
        panel1.setLayout(new GridLayoutManager(1, 1, new Insets(0, 0, 0, 0), -1, -1));
        peopleManagePanel = new JPanel();
        peopleManagePanel.setLayout(new GridLayoutManager(3, 1, new Insets(10, 10, 10, 0), -1, -1));
        peopleManagePanel.setMaximumSize(new Dimension(-1, -1));
        peopleManagePanel.setMinimumSize(new Dimension(-1, -1));
        peopleManagePanel.setPreferredSize(new Dimension(280, -1));
        panel1.add(peopleManagePanel, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, null, null, null, 0, false));
        final JScrollPane scrollPane1 = new JScrollPane();
        peopleManagePanel.add(scrollPane1, new GridConstraints(1, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_WANT_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_WANT_GROW, null, null, null, 0, false));
        peopleListTable = new JTable();
        peopleListTable.setGridColor(new Color(-12236470));
        peopleListTable.setRowHeight(36);
        peopleListTable.setShowVerticalLines(false);
        scrollPane1.setViewportView(peopleListTable);
        final JPanel panel2 = new JPanel();
        panel2.setLayout(new GridLayoutManager(1, 3, new Insets(0, 0, 0, 0), -1, -1));
        peopleManagePanel.add(panel2, new GridConstraints(2, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, null, null, null, 0, false));
        deleteButton = new JButton();
        deleteButton.setText("删除");
        panel2.add(deleteButton, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        final Spacer spacer1 = new Spacer();
        panel2.add(spacer1, new GridConstraints(0, 2, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_WANT_GROW, 1, null, null, null, 0, false));
        createPeopleButton = new JButton();
        createPeopleButton.setEnabled(true);
        createPeopleButton.setText("新建");
        panel2.add(createPeopleButton, new GridConstraints(0, 1, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        accountComboBox = new JComboBox();
        peopleManagePanel.add(accountComboBox, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
    }
}
