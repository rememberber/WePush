package com.fangxuele.tool.push.ui.form;

import com.fangxuele.tool.push.dao.TAccountMapper;
import com.fangxuele.tool.push.dao.TPeopleDataMapper;
import com.fangxuele.tool.push.dao.TPeopleImportConfigMapper;
import com.fangxuele.tool.push.dao.TPeopleMapper;
import com.fangxuele.tool.push.domain.TAccount;
import com.fangxuele.tool.push.domain.TPeople;
import com.fangxuele.tool.push.domain.TPeopleData;
import com.fangxuele.tool.push.domain.TPeopleImportConfig;
import com.fangxuele.tool.push.logic.MessageTypeEnum;
import com.fangxuele.tool.push.logic.PeopleImportWayEnum;
import com.fangxuele.tool.push.ui.listener.PeopleManageListener;
import com.fangxuele.tool.push.util.JTableUtil;
import com.fangxuele.tool.push.util.MybatisUtil;
import com.fangxuele.tool.push.util.UiThreadUtil;
import com.fangxuele.tool.push.util.UndoUtil;
import com.formdev.flatlaf.extras.FlatSVGIcon;
import com.intellij.uiDesigner.core.GridConstraints;
import com.intellij.uiDesigner.core.GridLayoutManager;
import com.intellij.uiDesigner.core.Spacer;
import lombok.Getter;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableColumnModel;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * PeopleEditForm
 */
@Getter
public class PeopleEditForm {
    private JPanel mainPanel;
    private JTextField searchTextField;
    private JButton searchButton;
    private JTable memberListTable;
    private JButton clearAllButton;
    private JButton importButton;
    private JButton exportButton;
    private JButton deleteButton;
    private JPanel memberTabUpPanel;
    private JProgressBar memberTabImportProgressBar;
    private JLabel memberTabCountLabel;
    private JLabel peopleNameLabel;
    private JLabel peopleAccountLabel;
    private JLabel peopleMsgTypeLabel;
    private JLabel lastImportWayLabel;

    private static PeopleEditForm peopleEditForm;

    private static final AtomicInteger dataTableLoadSeq = new AtomicInteger(0);
    private static final int PAGE_SIZE=100;
    private long currentPage;
    private String keyword="";
    private final JLabel pageLabel=new JLabel("0 / 0");
    private final JButton previousPageButton=new JButton("上一页");
    private final JButton nextPageButton=new JButton("下一页");
    private final JButton cancelImportButton=new JButton("取消导入");
    private boolean validSelection;
    private long totalRows;

    private static TPeopleMapper peopleMapper = MybatisUtil.getSqlSession().getMapper(TPeopleMapper.class);
    private static TPeopleDataMapper peopleDataMapper = MybatisUtil.getSqlSession().getMapper(TPeopleDataMapper.class);
    private static TAccountMapper accountMapper = MybatisUtil.getSqlSession().getMapper(TAccountMapper.class);
    private static TPeopleImportConfigMapper peopleImportConfigMapper = MybatisUtil.getSqlSession().getMapper(TPeopleImportConfigMapper.class);

    private PeopleEditForm() {
        UndoUtil.register(this);
        JPanel footer=(JPanel)clearAllButton.getParent();
        for(Component c:footer.getComponents())if(c instanceof JLabel label && label.getText().startsWith("注：列表仅展示"))footer.remove(c);
        JPanel pages=new JPanel(new FlowLayout(FlowLayout.LEFT,4,0));
        pages.add(previousPageButton);pages.add(pageLabel);pages.add(nextPageButton);
        footer.add(pages,new GridConstraints(0,0,1,1,GridConstraints.ANCHOR_WEST,GridConstraints.FILL_NONE,GridConstraints.SIZEPOLICY_CAN_SHRINK,GridConstraints.SIZEPOLICY_FIXED,null,null,null,0,false));
        previousPageButton.setEnabled(false);nextPageButton.setEnabled(false);
        for(Component c:memberTabUpPanel.getComponents())if(c instanceof Spacer && memberTabUpPanel.getComponentCount()>1){memberTabUpPanel.remove(c);break;}
        JButton cancel=cancelImportButton;
        cancel.setToolTipText("取消尚未提交的人群导入，保留现有数据");
        memberTabUpPanel.add(cancel,new GridConstraints(1,2,1,1,GridConstraints.ANCHOR_EAST,GridConstraints.FILL_NONE,GridConstraints.SIZEPOLICY_FIXED,GridConstraints.SIZEPOLICY_FIXED,null,null,null,0,false));
        cancel.addActionListener(e->{boolean requested=com.fangxuele.tool.push.util.AudienceImportStage.cancelManual(PeopleManageListener.selectedPeopleId);
            JOptionPane.showMessageDialog(mainPanel,requested?"已请求取消，导入将停止；原数据保留。":"当前没有可取消的手工导入。");});
        applySelectionActions();
        Timer stateTimer=new Timer(400,e->applySelectionActions());
        stateTimer.start();
        memberListTable.getSelectionModel().addListSelectionListener(e->applySelectionActions());
        previousPageButton.addActionListener(e->{if(PeopleManageListener.selectedPeopleId!=null&&currentPage>0)loadPage(PeopleManageListener.selectedPeopleId,keyword,currentPage-1);});
        nextPageButton.addActionListener(e->{if(PeopleManageListener.selectedPeopleId!=null)loadPage(PeopleManageListener.selectedPeopleId,keyword,currentPage+1);});
    }

    private void applySelectionActions(){
        Integer id=PeopleManageListener.selectedPeopleId;
        boolean selected=validSelection&&id!=null;
        boolean active=com.fangxuele.tool.push.util.AudienceImportStage.manualInProgress(id);
        cancelImportButton.setEnabled(selected&&com.fangxuele.tool.push.util.AudienceImportStage.canCancelManual(id));
        searchButton.setEnabled(selected);searchTextField.setEnabled(selected);
        importButton.setEnabled(selected&&!active);
        clearAllButton.setEnabled(selected&&!active&&totalRows>0);
        exportButton.setEnabled(selected&&totalRows>0);
        deleteButton.setEnabled(selected&&!active&&memberListTable.getSelectedRowCount()>0);
    }
    public static PeopleEditForm getInstance() {
        if (peopleEditForm == null) {
            peopleEditForm = new PeopleEditForm();
            peopleEditForm.getClearAllButton().setIcon(new FlatSVGIcon("icon/clear.svg"));
            peopleEditForm.getDeleteButton().setIcon(new FlatSVGIcon("icon/remove.svg"));
            peopleEditForm.getImportButton().setIcon(new FlatSVGIcon("icon/import.svg"));
            peopleEditForm.getExportButton().setIcon(new FlatSVGIcon("icon/export.svg"));
            peopleEditForm.getSearchButton().setIcon(new FlatSVGIcon("icon/find.svg"));
        }
        return peopleEditForm;
    }

    /**
     * 初始化tab
     */
    public static void init(String selectedPeopleName) {
        peopleEditForm = getInstance();
        peopleEditForm.getMemberTabImportProgressBar().setVisible(false);

        // 设置滚动条速度
//        peopleEditForm.getAccountEditScrollPane().getVerticalScrollBar().setUnitIncrement(15);
//        peopleEditForm.getAccountEditScrollPane().getVerticalScrollBar().setDoubleBuffered(true);
        clearAll();
    }

    /**
     * 初始化人群数据列表（查库离 EDT，回填回 EDT）
     *
     * @param peopleId
     */
    public static void initDataTable(int peopleId) {
        PeopleEditForm form=getInstance();
        form.searchTextField.setText("");
        loadPage(peopleId,"",0);
    }
    public static void refreshIfSelected(Integer peopleId){
        if(peopleId!=null&&java.util.Objects.equals(peopleId,PeopleManageListener.selectedPeopleId)){
            PeopleEditForm form=getInstance();loadPage(peopleId,form.keyword,form.currentPage);
        }
    }
    public static void search(String keyword){
        Integer peopleId=PeopleManageListener.selectedPeopleId;
        if(peopleId!=null)loadPage(peopleId,keyword==null?"":keyword.trim(),0);
    }
    private record Page(TPeople people,TAccount account,TPeopleImportConfig config,long total,long filtered,long page,List<TPeopleData> rows){}
    private static void loadPage(int peopleId,String keyword,long requested){
        PeopleEditForm form=getInstance();
        int seq=dataTableLoadSeq.incrementAndGet();
        form.previousPageButton.setEnabled(false);form.nextPageButton.setEnabled(false);
        form.validSelection=false;form.applySelectionActions();
        UiThreadUtil.runOffUi(()->{
            try {
                Page page=MybatisUtil.withSessionLock(()->{
                    TPeople people=peopleMapper.selectByPrimaryKey(peopleId);
                    if(people==null)return null;
                    TAccount account=accountMapper.selectByPrimaryKey(people.getAccountId());
                    long total=java.util.Optional.ofNullable(peopleDataMapper.countByPeopleId(peopleId)).orElse(0L);
                    long filtered=java.util.Optional.ofNullable(peopleDataMapper.countSearch(peopleId,keyword)).orElse(0L);
                    long index=Math.max(0,Math.min(requested,(Math.max(1,filtered)-1)/PAGE_SIZE));
                    return new Page(people,account,peopleImportConfigMapper.selectByPeopleId(peopleId),total,filtered,index,
                        peopleDataMapper.selectPage(peopleId,keyword,PAGE_SIZE,index*PAGE_SIZE));
                });
                UiThreadUtil.runOnUi(()->{
                    if(seq!=dataTableLoadSeq.get()||!java.util.Objects.equals(PeopleManageListener.selectedPeopleId,peopleId))return;
                    if(page==null){clearAll();return;}
                    form.keyword=keyword;form.currentPage=page.page();
                    form.peopleNameLabel.setText(page.people().getPeopleName());
                    form.peopleAccountLabel.setText(page.account()==null?"-":page.account().getAccountName());
                    form.peopleMsgTypeLabel.setText(MessageTypeEnum.getName(page.people().getMsgType()));
                    form.memberTabCountLabel.setText(String.valueOf(page.total()));
                    String source="-";
                    if(page.config()!=null){try{source=PeopleImportWayEnum.getName(Integer.parseInt(page.config().getLastWay()));}catch(NumberFormatException ignored){source="手工";}}
                    form.lastImportWayLabel.setText(source);
                    long pages=(page.filtered()+PAGE_SIZE-1)/PAGE_SIZE;
                    form.pageLabel.setText((pages==0?0:page.page()+1)+" / "+pages+"（匹配 "+page.filtered()+"）");
                    form.previousPageButton.setEnabled(page.page()>0);form.nextPageButton.setEnabled(page.page()+1<pages);
                    form.validSelection=page.account()!=null;
                    form.totalRows=page.total();
                    initPeopleDataTable(page.rows());form.applySelectionActions();
                });
            }catch(Exception ex){UiThreadUtil.runOnUi(()->{if(seq==dataTableLoadSeq.get())JOptionPane.showMessageDialog(form.mainPanel,"读取人群失败，请重试。","提示",JOptionPane.WARNING_MESSAGE);});}
        });
    }
    public static void initPeopleDataTable(List<TPeopleData> rows){
        JTable table=getInstance().memberListTable;
        DefaultTableModel model=new DefaultTableModel(null,new String[]{"PIN","VarData","id"}){
            @Override public boolean isCellEditable(int row,int column){return false;}
        };
        for(TPeopleData row:rows)model.addRow(new Object[]{row.getPin(),row.getVarData(),row.getId()});
        table.setModel(model);JTableUtil.hideColumn(table,2);
    }

    public static void clearAll() {
        getInstance();
        dataTableLoadSeq.incrementAndGet();
        PeopleManageListener.selectedPeopleId = null;
        peopleEditForm.currentPage=0;peopleEditForm.keyword="";
        peopleEditForm.searchTextField.setText("");
        peopleEditForm.pageLabel.setText("0 / 0");peopleEditForm.previousPageButton.setEnabled(false);peopleEditForm.nextPageButton.setEnabled(false);
        peopleEditForm.validSelection=false;peopleEditForm.totalRows=0;
        peopleEditForm.applySelectionActions();

        peopleEditForm.getPeopleNameLabel().setText("请在左侧选择或新建人群");
        peopleEditForm.getMemberTabCountLabel().setText("-");
        peopleEditForm.getPeopleAccountLabel().setText("-");
        peopleEditForm.getPeopleMsgTypeLabel().setText("-");
        peopleEditForm.getLastImportWayLabel().setText("-");

        // 人群数据列表
        JTable memberListTable = peopleEditForm.getMemberListTable();
        String[] headerNames = {"PIN", "VarData", "id"};
        DefaultTableModel model = new DefaultTableModel(null, headerNames);
        memberListTable.setModel(model);

        // 隐藏id列
        JTableUtil.hideColumn(memberListTable, 2);
        // 设置列宽
        TableColumnModel tableColumnModel = memberListTable.getColumnModel();
        tableColumnModel.getColumn(0).setPreferredWidth(peopleEditForm.getImportButton().getWidth() * 3);
        tableColumnModel.getColumn(0).setMaxWidth(peopleEditForm.getImportButton().getWidth() * 3);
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
        mainPanel = new JPanel();
        mainPanel.setLayout(new GridLayoutManager(4, 1, new Insets(10, 0, 10, 10), -1, -1));
        final JPanel panel1 = new JPanel();
        panel1.setLayout(new GridLayoutManager(1, 2, new Insets(0, 0, 0, 0), -1, -1));
        mainPanel.add(panel1, new GridConstraints(1, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, null, null, null, 0, false));
        searchTextField = new JTextField();
        panel1.add(searchTextField, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_WANT_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        searchButton = new JButton();
        searchButton.setText("搜索");
        panel1.add(searchButton, new GridConstraints(0, 1, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        final JScrollPane scrollPane1 = new JScrollPane();
        mainPanel.add(scrollPane1, new GridConstraints(2, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_WANT_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_WANT_GROW, null, null, null, 0, false));
        memberListTable = new JTable();
        memberListTable.setGridColor(new Color(-12236470));
        memberListTable.setMinimumSize(new Dimension(30, 30));
        memberListTable.setRowHeight(36);
        scrollPane1.setViewportView(memberListTable);
        final JPanel panel2 = new JPanel();
        panel2.setLayout(new GridLayoutManager(1, 6, new Insets(0, 0, 0, 0), -1, -1));
        mainPanel.add(panel2, new GridConstraints(3, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, null, null, null, 0, false));
        clearAllButton = new JButton();
        clearAllButton.setText("清空");
        panel2.add(clearAllButton, new GridConstraints(0, 2, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        importButton = new JButton();
        importButton.setText("导入");
        panel2.add(importButton, new GridConstraints(0, 4, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        exportButton = new JButton();
        exportButton.setText("导出");
        panel2.add(exportButton, new GridConstraints(0, 5, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        deleteButton = new JButton();
        deleteButton.setText("删除");
        panel2.add(deleteButton, new GridConstraints(0, 3, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        final Spacer spacer1 = new Spacer();
        panel2.add(spacer1, new GridConstraints(0, 1, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_WANT_GROW, 1, null, null, null, 0, false));
        final JLabel label1 = new JLabel();
        label1.setText("注：列表仅展示20条数据，查看更多请导出");
        panel2.add(label1, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_FIXED, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        memberTabUpPanel = new JPanel();
        memberTabUpPanel.setLayout(new GridLayoutManager(6, 3, new Insets(0, 0, 0, 0), -1, -1));
        mainPanel.add(memberTabUpPanel, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, null, null, null, 0, false));
        memberTabImportProgressBar = new JProgressBar();
        memberTabUpPanel.add(memberTabImportProgressBar, new GridConstraints(5, 0, 1, 3, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_WANT_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        final Spacer spacer2 = new Spacer();
        memberTabUpPanel.add(spacer2, new GridConstraints(1, 2, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_WANT_GROW, 1, null, null, null, 0, false));
        final JLabel label2 = new JLabel();
        label2.setText("人群数量：");
        memberTabUpPanel.add(label2, new GridConstraints(1, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_FIXED, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        final JLabel label3 = new JLabel();
        label3.setText("人群名称：");
        memberTabUpPanel.add(label3, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_FIXED, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        peopleNameLabel = new JLabel();
        peopleNameLabel.setText("-");
        memberTabUpPanel.add(peopleNameLabel, new GridConstraints(0, 1, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_FIXED, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        final JLabel label4 = new JLabel();
        label4.setText("所属账号：");
        memberTabUpPanel.add(label4, new GridConstraints(2, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_FIXED, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        peopleAccountLabel = new JLabel();
        peopleAccountLabel.setText("-");
        memberTabUpPanel.add(peopleAccountLabel, new GridConstraints(2, 1, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_FIXED, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        peopleMsgTypeLabel = new JLabel();
        peopleMsgTypeLabel.setText("-");
        memberTabUpPanel.add(peopleMsgTypeLabel, new GridConstraints(3, 1, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_FIXED, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        lastImportWayLabel = new JLabel();
        lastImportWayLabel.setText("-");
        memberTabUpPanel.add(lastImportWayLabel, new GridConstraints(4, 1, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_FIXED, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        final JLabel label5 = new JLabel();
        label5.setText("所属消息类型：");
        memberTabUpPanel.add(label5, new GridConstraints(3, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_FIXED, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        final JLabel label6 = new JLabel();
        label6.setText("上次导入方式：");
        memberTabUpPanel.add(label6, new GridConstraints(4, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_FIXED, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        memberTabCountLabel = new JLabel();
        memberTabCountLabel.setText("-");
        memberTabUpPanel.add(memberTabCountLabel, new GridConstraints(1, 1, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_FIXED, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
    }

    /**
     * @noinspection ALL
     */
    public JComponent $$$getRootComponent$$$() {
        return mainPanel;
    }

}
