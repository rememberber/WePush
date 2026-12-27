package com.fangxuele.tool.push.ui.dialog.importway;

import cn.hutool.core.lang.UUID;
import cn.hutool.core.thread.ThreadUtil;
import cn.hutool.json.JSONUtil;
import cn.hutool.log.Log;
import cn.hutool.log.LogFactory;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.fangxuele.tool.push.App;
import com.fangxuele.tool.push.dao.TPeopleDataMapper;
import com.fangxuele.tool.push.dao.TPeopleImportConfigMapper;
import com.fangxuele.tool.push.dao.TPeopleMapper;
import com.fangxuele.tool.push.domain.TPeople;
import com.fangxuele.tool.push.domain.TPeopleData;
import com.fangxuele.tool.push.domain.TPeopleImportConfig;
import com.fangxuele.tool.push.logic.PeopleImportWayEnum;
import com.fangxuele.tool.push.logic.msgsender.DingMsgSender;
import com.fangxuele.tool.push.ui.UiConsts;
import com.fangxuele.tool.push.ui.dialog.importway.config.DingImportConfig;
import com.fangxuele.tool.push.ui.form.PeopleEditForm;
import com.fangxuele.tool.push.util.ComponentUtil;
import com.fangxuele.tool.push.util.DingTalkApiUtil;
import com.fangxuele.tool.push.util.MybatisUtil;
import com.fangxuele.tool.push.util.AudienceImportStage;
import com.fangxuele.tool.push.util.AudienceImportReport;
import com.fangxuele.tool.push.util.SqliteUtil;
import com.fangxuele.tool.push.util.UiThreadUtil;
import com.formdev.flatlaf.extras.FlatSVGIcon;
import com.google.common.collect.Maps;
import com.intellij.uiDesigner.core.GridConstraints;
import com.intellij.uiDesigner.core.GridLayoutManager;
import org.apache.commons.lang3.exception.ExceptionUtils;

import javax.swing.*;
import javax.swing.plaf.FontUIResource;
import javax.swing.text.StyleContext;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class ImportByDing extends JDialog {
    private JPanel contentPane;
    private JComboBox dingDeptsComboBox;
    private JButton dingImportAllButton;
    private JButton dingDeptsRefreshButton;
    private JButton dingDeptsImportButton;

    private static final Log logger = LogFactory.get();

    private Integer peopleId;

    private TPeople tPeople;

    private static TPeopleDataMapper peopleDataMapper = MybatisUtil.getSqlSession().getMapper(TPeopleDataMapper.class);
    private static TPeopleMapper peopleMapper = MybatisUtil.getSqlSession().getMapper(TPeopleMapper.class);
    private static TPeopleImportConfigMapper peopleImportConfigMapper = MybatisUtil.getSqlSession().getMapper(TPeopleImportConfigMapper.class);

    /**
     * 企业号部门名称->部门ID
     */
    private Map<String, Long> wxCpDeptNameToIdMap = Maps.newHashMap();

    /**
     * 企业号部门ID>部门名称
     */
    private Map<Long, String> wxCpIdToDeptNameMap = Maps.newHashMap();

    public ImportByDing(Integer peopleId) {
        super(App.mainFrame,"通过钉钉通讯录导入");
        setContentPane(contentPane);setModal(true);
        ComponentUtil.setPreferSizeAndLocateToCenter(this,0.3,0.2);
        this.peopleId=peopleId;tPeople=peopleMapper.selectByPrimaryKey(peopleId);
        if(tPeople==null)throw new IllegalStateException("人群已删除");
        dingDeptsImportButton.setIcon(new FlatSVGIcon("icon/import.svg"));
        dingImportAllButton.setIcon(new FlatSVGIcon("icon/import.svg"));
        dingDeptsRefreshButton.setIcon(new FlatSVGIcon("icon/refresh.svg"));
        dingDeptsRefreshButton.addActionListener(e->{
            dingDeptsRefreshButton.setEnabled(false);
            UiThreadUtil.runOffUi(()->{
                try{
                    Map<String,Long> labels=departments(token());
                    UiThreadUtil.runOnUi(()->{
                        wxCpDeptNameToIdMap=labels;dingDeptsComboBox.removeAllItems();labels.keySet().forEach(dingDeptsComboBox::addItem);
                    });
                }catch(Exception ex){UiThreadUtil.runOnUi(()->JOptionPane.showMessageDialog(this,"读取部门失败，请检查账号及权限"));}
                finally{UiThreadUtil.runOnUi(()->dingDeptsRefreshButton.setEnabled(true));}
            });
        });
        dingDeptsImportButton.addActionListener(e->{
            Long id=wxCpDeptNameToIdMap.get(dingDeptsComboBox.getSelectedItem());
            if(id==null){JOptionPane.showMessageDialog(this,"请先刷新并选择部门");return;}
            UiThreadUtil.runOffUi(()->manualImport(2,id));dispose();
        });
        dingImportAllButton.addActionListener(e->{UiThreadUtil.runOffUi(this::importDingAll);dispose();});
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        contentPane.registerKeyboardAction(e->dispose(),KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE,0),JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT);
    }
    public void importDingAll(){manualImport(1,null);}
    private void manualImport(int type,Long deptId){
        PeopleEditForm form=PeopleEditForm.getInstance();
        UiThreadUtil.runOnUi(()->{form.getImportButton().setEnabled(false);form.getMemberTabImportProgressBar().setIndeterminate(true);form.getMemberTabImportProgressBar().setVisible(true);});
        try{
            refresh(type,deptId,false);
            UiThreadUtil.runOnUi(()->{PeopleEditForm.refreshIfSelected(peopleId);JOptionPane.showMessageDialog(App.mainFrame,"导入完成！");});
        }catch(Exception ex){
            UiThreadUtil.runOnUi(()->AudienceImportReport.showFailure(App.mainFrame,ex));
        }finally{
            UiThreadUtil.runOnUi(()->{form.getImportButton().setEnabled(true);form.getMemberTabImportProgressBar().setVisible(false);form.getMemberTabImportProgressBar().setIndeterminate(false);});
        }
    }
    private String token(){
        String token=DingMsgSender.getAccessTokenTimedCache(tPeople.getAccountId()).get("accessToken");
        if(token==null||token.isBlank())throw new IllegalStateException("钉钉账号无法获取访问令牌");
        return java.net.URLEncoder.encode(token,java.nio.charset.StandardCharsets.UTF_8);
    }
    private JSONObject request(String url){
        JSONObject result;
        try{result=DingTalkApiUtil.get(url);}catch(java.io.IOException ex){throw new IllegalStateException("钉钉通讯录网络请求失败");}
        if(result==null||!result.containsKey("errcode")||result.getIntValue("errcode")!=0)
            throw new IllegalStateException("钉钉通讯录请求失败，请检查账号及读取权限");
        return result;
    }
    private Map<String,Long> departments(String token){
        JSONObject response=request("https://oapi.dingtalk.com/department/list?access_token="+token);
        JSONArray list=response.getJSONArray("department");
        if(list==null)throw new IllegalStateException("钉钉部门列表响应无效");
        Map<String,Long> result=new java.util.LinkedHashMap<>();
        result.put("根部门 [1]",1L);
        for(int i=0;i<list.size();i++){
            JSONObject dept=list.getJSONObject(i);Long id=dept.getLong("id");
            if(id==null||id<1)throw new IllegalStateException("钉钉返回无效部门编号");
            result.put(dept.getString("name")+" ["+id+"]",id);
        }
        return result;
    }
    private void refresh(int type,Long deptId,boolean silent){
        if(type!=1&&(type!=2||deptId==null||deptId<1))throw new IllegalArgumentException("钉钉来源配置无效");
        String now=SqliteUtil.nowDateForSqlite(),version=UUID.fastUUID().toString(true);
        TPeopleImportConfig cfg=new TPeopleImportConfig();cfg.setPeopleId(peopleId);
        cfg.setLastWay(String.valueOf(PeopleImportWayEnum.BY_DING_CODE));cfg.setAppVersion(UiConsts.APP_VERSION);
        cfg.setLastDataVersion(version);cfg.setModifiedTime(now);
        DingImportConfig settings=new DingImportConfig();settings.setUserType(type);settings.setDeptId(deptId);
        cfg.setLastWayConfig(JSONUtil.toJsonStr(settings));
        try(AudienceImportStage stage=new AudienceImportStage(cfg,silent)){
            String token=token();
            java.util.Set<Long> ids=type==1?new java.util.LinkedHashSet<>(departments(token).values()):java.util.Set.of(deptId);
            for(Long dept:ids){
                java.util.Set<String> seen=new java.util.HashSet<>();
                for(long offset=0;;offset+=100){
                    if(offset>500000)throw new IllegalStateException("钉钉名单超过导入上限");
                    JSONObject response=request("https://oapi.dingtalk.com/user/simplelist?access_token="+token+"&department_id="+dept+"&offset="+offset+"&size=100");
                    JSONArray users=response.getJSONArray("userlist");
                    if(users==null)throw new IllegalStateException("钉钉分页名单无效");
                    Boolean more=response.getBoolean("hasMore");if(more==null)more=response.getBoolean("has_more");
                    if(users.isEmpty()){
                        if(Boolean.TRUE.equals(more))throw new IllegalStateException("钉钉分页不完整");
                        break;
                    }
                    for(int i=0;i<users.size();i++){
                        JSONObject user=users.getJSONObject(i);String id=user.getString("userid");
                        if(!seen.add(id))throw new IllegalStateException("钉钉部门分页重复，无法确认完整名单");
                        stage.add(ImportByFile.dataRow(peopleId,new String[]{id,user.getString("name")},version,now));
                    }
                    if(Boolean.FALSE.equals(more))break;
                }
            }
            stage.commit();
        }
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
        contentPane = new JPanel();
        contentPane.setLayout(new GridLayoutManager(2, 1, new Insets(10, 10, 10, 10), -1, -1));
        final JPanel panel1 = new JPanel();
        panel1.setLayout(new GridLayoutManager(1, 1, new Insets(0, 0, 0, 0), -1, -1));
        contentPane.add(panel1, new GridConstraints(1, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, 1, null, null, null, 0, false));
        final JPanel panel2 = new JPanel();
        panel2.setLayout(new GridLayoutManager(1, 1, new Insets(0, 0, 0, 0), -1, -1));
        panel1.add(panel2, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, null, null, null, 0, false));
        dingImportAllButton = new JButton();
        Font dingImportAllButtonFont = this.$$$getFont$$$(null, Font.PLAIN, -1, dingImportAllButton.getFont());
        if (dingImportAllButtonFont != null) dingImportAllButton.setFont(dingImportAllButtonFont);
        dingImportAllButton.setText("导入通讯录中所有用户");
        panel2.add(dingImportAllButton, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, null, null, null, 0, false));
        final JPanel panel3 = new JPanel();
        panel3.setLayout(new GridLayoutManager(1, 4, new Insets(0, 0, 0, 0), -1, -1));
        contentPane.add(panel3, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, null, null, null, 0, false));
        dingDeptsComboBox = new JComboBox();
        final DefaultComboBoxModel defaultComboBoxModel1 = new DefaultComboBoxModel();
        dingDeptsComboBox.setModel(defaultComboBoxModel1);
        panel3.add(dingDeptsComboBox, new GridConstraints(0, 1, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_WANT_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, null, null, null, 0, false));
        dingDeptsRefreshButton = new JButton();
        Font dingDeptsRefreshButtonFont = this.$$$getFont$$$(null, Font.PLAIN, -1, dingDeptsRefreshButton.getFont());
        if (dingDeptsRefreshButtonFont != null) dingDeptsRefreshButton.setFont(dingDeptsRefreshButtonFont);
        dingDeptsRefreshButton.setText("刷新");
        panel3.add(dingDeptsRefreshButton, new GridConstraints(0, 2, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_HORIZONTAL, 1, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        final JLabel label1 = new JLabel();
        label1.setText("按部门导入");
        panel3.add(label1, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_FIXED, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        dingDeptsImportButton = new JButton();
        dingDeptsImportButton.setText("导入");
        panel3.add(dingDeptsImportButton, new GridConstraints(0, 3, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
    }

    /**
     * @noinspection ALL
     */
    private Font $$$getFont$$$(String fontName, int style, int size, Font currentFont) {
        if (currentFont == null) return null;
        String resultName;
        if (fontName == null) {
            resultName = currentFont.getName();
        } else {
            Font testFont = new Font(fontName, Font.PLAIN, 10);
            if (testFont.canDisplay('a') && testFont.canDisplay('1')) {
                resultName = fontName;
            } else {
                resultName = currentFont.getName();
            }
        }
        Font font = new Font(resultName, style >= 0 ? style : currentFont.getStyle(), size >= 0 ? size : currentFont.getSize());
        boolean isMac = System.getProperty("os.name", "").toLowerCase(Locale.ENGLISH).startsWith("mac");
        Font fontWithFallback = isMac ? new Font(font.getFamily(), font.getStyle(), font.getSize()) : new StyleContext().getFont(font.getFamily(), font.getStyle(), font.getSize());
        return fontWithFallback instanceof FontUIResource ? fontWithFallback : new FontUIResource(fontWithFallback);
    }

    /**
     * @noinspection ALL
     */
    public JComponent $$$getRootComponent$$$() {
        return contentPane;
    }

    public void reImport(){
        TPeopleImportConfig cfg=AudienceImportStage.requireReplayable(peopleImportConfigMapper.selectByPeopleId(peopleId));
        DingImportConfig settings=JSONUtil.toBean(cfg.getLastWayConfig(),DingImportConfig.class);
        if(settings==null||settings.getUserType()==null)throw new IllegalStateException("钉钉刷新配置无效");
        if(settings.getUserType()==1&&!"WEPUSH_REPLAYABLE".equals(cfg.getRemark()))
            throw new IllegalStateException("旧版钉钉全员来源仅包含根部门，请先预览并确认完整通讯录导入，再启用自动刷新");
        try{refresh(settings.getUserType(),settings.getDeptId(),true);}
        catch(Exception ex){throw new IllegalStateException("钉钉人群刷新失败，已取消本次执行",ex);}
        finally{dispose();}
    }
}
