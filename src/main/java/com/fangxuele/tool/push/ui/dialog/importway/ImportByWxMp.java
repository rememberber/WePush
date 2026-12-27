package com.fangxuele.tool.push.ui.dialog.importway;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.lang.UUID;
import cn.hutool.core.thread.ThreadUtil;
import cn.hutool.json.JSONUtil;
import cn.hutool.log.Log;
import cn.hutool.log.LogFactory;
import com.fangxuele.tool.push.App;
import com.fangxuele.tool.push.dao.TPeopleDataMapper;
import com.fangxuele.tool.push.dao.TPeopleImportConfigMapper;
import com.fangxuele.tool.push.dao.TPeopleMapper;
import com.fangxuele.tool.push.dao.TWxMpUserMapper;
import com.fangxuele.tool.push.domain.TPeople;
import com.fangxuele.tool.push.domain.TPeopleData;
import com.fangxuele.tool.push.domain.TPeopleImportConfig;
import com.fangxuele.tool.push.domain.TWxMpUser;
import com.fangxuele.tool.push.logic.PeopleImportWayEnum;
import com.fangxuele.tool.push.logic.msgsender.WxMpTemplateMsgSender;
import com.fangxuele.tool.push.ui.UiConsts;
import com.fangxuele.tool.push.ui.dialog.importway.config.WxMpImportConfig;
import com.fangxuele.tool.push.ui.form.PeopleEditForm;
import com.fangxuele.tool.push.util.ComponentUtil;
import com.fangxuele.tool.push.util.MybatisUtil;
import com.fangxuele.tool.push.util.AudienceImportStage;
import com.fangxuele.tool.push.util.AudienceImportReport;
import com.fangxuele.tool.push.util.SqliteUtil;
import com.fangxuele.tool.push.util.UiThreadUtil;
import com.formdev.flatlaf.extras.FlatSVGIcon;
import com.intellij.uiDesigner.core.GridConstraints;
import com.intellij.uiDesigner.core.GridLayoutManager;
import com.intellij.uiDesigner.core.Spacer;
import lombok.Getter;
import me.chanjar.weixin.common.error.WxErrorException;
import me.chanjar.weixin.mp.api.WxMpService;
import me.chanjar.weixin.mp.bean.result.WxMpUser;
import me.chanjar.weixin.mp.bean.result.WxMpUserList;
import me.chanjar.weixin.mp.bean.tag.WxTagListUser;
import me.chanjar.weixin.mp.bean.tag.WxUserTag;
import org.apache.commons.compress.utils.Lists;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.time.DateFormatUtils;
import org.jetbrains.annotations.NotNull;

import javax.swing.*;
import javax.swing.plaf.FontUIResource;
import javax.swing.text.StyleContext;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.List;
import java.util.*;

@Getter
public class ImportByWxMp extends JDialog {
    private JPanel contentPane;
    private JComboBox memberImportTagComboBox;
    private JButton memberImportAllButton;
    private JButton memberImportTagFreshButton;
    private JButton memberImportTagButton;
    private JButton memberImportTagRetainButton;
    private JPanel importOptionPanel;
    private JCheckBox importOptionOpenIdCheckBox;
    private JCheckBox importOptionBasicInfoCheckBox;
    private JCheckBox importOptionAvatarCheckBox;
    private JButton clearDbCacheButton;

    private static final Log logger = LogFactory.get();

    private static TPeopleDataMapper peopleDataMapper = MybatisUtil.getSqlSession().getMapper(TPeopleDataMapper.class);
    private static TPeopleMapper peopleMapper = MybatisUtil.getSqlSession().getMapper(TPeopleMapper.class);
    private static TPeopleImportConfigMapper peopleImportConfigMapper = MybatisUtil.getSqlSession().getMapper(TPeopleImportConfigMapper.class);
    private static TWxMpUserMapper tWxMpUserMapper = MybatisUtil.getSqlSession().getMapper(TWxMpUserMapper.class);

    public static Map<String, Long> userTagMap = new HashMap<>();
    /**
     * 用于导入多个标签的用户时去重判断
     */
    private Set<String> tagUserSet;

    private Integer peopleId;

    private TPeople tPeople;

    public ImportByWxMp(Integer peopleId) {
        super(App.mainFrame, "通过微信公众平台导入人群");
        setContentPane(contentPane);
        setModal(true);
        ComponentUtil.setPreferSizeAndLocateToCenter(this, 0.3, 0.3);
        getRootPane().setDefaultButton(memberImportAllButton);

        this.peopleId = peopleId;
        tPeople = peopleMapper.selectByPrimaryKey(peopleId);

        memberImportAllButton.setIcon(new FlatSVGIcon("icon/import.svg"));
        memberImportTagButton.setIcon(new FlatSVGIcon("icon/import.svg"));
        memberImportTagRetainButton.setIcon(new FlatSVGIcon("icon/import.svg"));
        memberImportTagFreshButton.setIcon(new FlatSVGIcon("icon/refresh.svg"));

        // 公众号-导入全员按钮事件
        memberImportAllButton.addActionListener(e -> {
            boolean importBasicInfo = importOptionBasicInfoCheckBox.isSelected();
            boolean importAvatar = importOptionAvatarCheckBox.isSelected();
            ThreadUtil.execute(() -> importWxAll(importBasicInfo, importAvatar));
            dispose();
        });

        // 公众号-刷新可选的标签按钮事件
        memberImportTagFreshButton.addActionListener(e -> {
            WxMpService wxMpService = WxMpTemplateMsgSender.getWxMpService(tPeople.getAccountId());
            if (wxMpService.getWxMpConfigStorage() == null) {
                return;
            }
            memberImportTagFreshButton.setEnabled(false);
            UiThreadUtil.runOffUi(() -> {
                try {
                    List<WxUserTag> wxUserTagList = wxMpService.getUserTagService().tagGet();
                    Map<String, Long> newUserTagMap = new HashMap<>();
                    List<String> items = new ArrayList<>();
                    for (WxUserTag wxUserTag : wxUserTagList) {
                        String item = wxUserTag.getName() + "/" + wxUserTag.getCount() + "用户";
                        items.add(item);
                        newUserTagMap.put(item, wxUserTag.getId());
                    }
                    UiThreadUtil.runOnUi(() -> {
                        memberImportTagComboBox.removeAllItems();
                        userTagMap = newUserTagMap;
                        for (String item : items) {
                            memberImportTagComboBox.addItem(item);
                        }
                    });
                } catch (Exception e1) {
                    UiThreadUtil.runOnUi(() -> JOptionPane.showMessageDialog(App.mainFrame, "刷新失败！\n\n" + e1.getMessage(), "失败",
                            JOptionPane.ERROR_MESSAGE));
                    logger.error(e1);
                    e1.printStackTrace();
                } finally {
                    UiThreadUtil.runOnUi(() -> memberImportTagFreshButton.setEnabled(true));
                }
            });
        });

        // 公众号-导入选择的标签分组用户按钮事件(取并集)
        memberImportTagButton.addActionListener(e -> {
            Object selectedTagItem = memberImportTagComboBox.getSelectedItem();
            boolean importBasicInfo = importOptionBasicInfoCheckBox.isSelected();
            boolean importAvatar = importOptionAvatarCheckBox.isSelected();
            ThreadUtil.execute(() -> {
                PeopleEditForm peopleEditForm = PeopleEditForm.getInstance();
                JProgressBar progressBar = peopleEditForm.getMemberTabImportProgressBar();

                try {
                    if (selectedTagItem != null && StringUtils.isNotEmpty(selectedTagItem.toString())) {
                        Long selectedTagId = userTagMap.get(selectedTagItem);
                        if (selectedTagId == null) {
                            UiThreadUtil.runOnUi(() -> JOptionPane.showMessageDialog(App.mainFrame, "请先选择需要导入的标签！", "提示",
                                    JOptionPane.INFORMATION_MESSAGE));
                            return;
                        }
                        getMpUserListByTag(selectedTagId, false, importBasicInfo, importAvatar);
                        UiThreadUtil.runOnUi(() -> {
                            PeopleEditForm.refreshIfSelected(peopleId);
                            JOptionPane.showMessageDialog(App.mainFrame, "导入完成！", "完成",
                                    JOptionPane.INFORMATION_MESSAGE);
                        });
                    } else {
                        UiThreadUtil.runOnUi(() -> JOptionPane.showMessageDialog(App.mainFrame, "请先选择需要导入的标签！", "提示",
                                JOptionPane.INFORMATION_MESSAGE));
                    }
                } catch (Exception e1) {
                    UiThreadUtil.runOnUi(() -> AudienceImportReport.showFailure(App.mainFrame,e1));
                    logger.error(e1);
                } finally {
                    UiThreadUtil.runOnUi(() -> {
                        progressBar.setIndeterminate(false);
                        progressBar.setValue(progressBar.getMaximum());
                        progressBar.setVisible(false);
                    });
                }
            });
        });

        // 公众号-导入选择的标签分组用户按钮事件(取交集)
        memberImportTagRetainButton.addActionListener(e -> {
            Object selectedTagItem = memberImportTagComboBox.getSelectedItem();
            boolean importBasicInfo = importOptionBasicInfoCheckBox.isSelected();
            boolean importAvatar = importOptionAvatarCheckBox.isSelected();
            ThreadUtil.execute(() -> {
                PeopleEditForm peopleEditForm = PeopleEditForm.getInstance();
                JProgressBar progressBar = peopleEditForm.getMemberTabImportProgressBar();

                try {
                    if (selectedTagItem != null && StringUtils.isNotEmpty(selectedTagItem.toString())) {
                        Long selectedTagId = userTagMap.get(selectedTagItem);
                        if (selectedTagId == null) {
                            UiThreadUtil.runOnUi(() -> JOptionPane.showMessageDialog(App.mainFrame, "请先选择需要导入的标签！", "提示",
                                    JOptionPane.INFORMATION_MESSAGE));
                            return;
                        }
                        getMpUserListByTag(selectedTagId, true, importBasicInfo, importAvatar);
                        UiThreadUtil.runOnUi(() -> {
                            PeopleEditForm.refreshIfSelected(peopleId);
                            JOptionPane.showMessageDialog(App.mainFrame, "导入完成！", "完成",
                                    JOptionPane.INFORMATION_MESSAGE);
                        });
                    } else {
                        UiThreadUtil.runOnUi(() -> JOptionPane.showMessageDialog(App.mainFrame, "请先选择需要导入的标签！", "提示",
                                JOptionPane.INFORMATION_MESSAGE));
                    }
                } catch (Exception e1) {
                    UiThreadUtil.runOnUi(() -> AudienceImportReport.showFailure(App.mainFrame,e1));
                    logger.error(e1);
                    e1.printStackTrace();
                } finally {
                    UiThreadUtil.runOnUi(() -> {
                        progressBar.setIndeterminate(false);
                        progressBar.setValue(progressBar.getMaximum());
                        progressBar.setVisible(false);
                    });
                }
            });
        });

        // 公众号-清空本地缓存按钮事件
        clearDbCacheButton.addActionListener(e -> {
            int count = tWxMpUserMapper.deleteAll();
            JOptionPane.showMessageDialog(App.mainFrame, "清理完毕！\n\n共清理：" + count + "条本地数据", "提示",
                    JOptionPane.INFORMATION_MESSAGE);
        });

        // call onCancel() when cross is clicked
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            public void windowClosing(WindowEvent e) {
                onCancel();
            }
        });

        // call onCancel() on ESCAPE
        contentPane.registerKeyboardAction(e -> onCancel(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT);
    }

    private void onCancel() {
        // add your code here if necessary
        dispose();
    }

    /**
     * 导入微信全员
     */
    public void importWxAll(boolean importBasicInfo, boolean importAvatar) {
        PeopleEditForm instance = PeopleEditForm.getInstance();
        JProgressBar progressBar = instance.getMemberTabImportProgressBar();
        UiThreadUtil.runOnUi(() -> instance.getImportButton().setEnabled(false));

        try {
            getMpUserList(importBasicInfo, importAvatar);
            UiThreadUtil.runOnUi(() -> {
                PeopleEditForm.refreshIfSelected(peopleId);
                progressBar.setVisible(false);
                JOptionPane.showMessageDialog(App.mainFrame, "导入完成！", "完成", JOptionPane.INFORMATION_MESSAGE);
            });
        } catch (Exception e1) {
            UiThreadUtil.runOnUi(() -> AudienceImportReport.showFailure(App.mainFrame,e1));
            logger.error(e1);
            e1.printStackTrace();
        } finally {
            UiThreadUtil.runOnUi(() -> {
                progressBar.setIndeterminate(false);
                progressBar.setVisible(false);
                instance.getImportButton().setEnabled(true);
            });
        }
    }

    /**
     * 拉取公众平台用户列表
     */
    public void getMpUserList(boolean importBasicInfo, boolean importAvatar) throws WxErrorException {
        refreshMp(1,null,importBasicInfo,importAvatar,false);
    }

    private void refreshMp(int type,Long tagId,boolean basic,boolean avatar,boolean silent) throws WxErrorException {
        WxMpService service=WxMpTemplateMsgSender.getWxMpService(tPeople.getAccountId());
        if(service==null||service.getWxMpConfigStorage()==null)throw new IllegalStateException("公众号账号未配置");
        String now=SqliteUtil.nowDateForSqlite(),version=UUID.fastUUID().toString(true);
        TPeopleImportConfig cfg=new TPeopleImportConfig();cfg.setPeopleId(peopleId);
        cfg.setLastWay(String.valueOf(PeopleImportWayEnum.BY_WX_MP_CODE));cfg.setAppVersion(UiConsts.APP_VERSION);
        cfg.setLastDataVersion(version);cfg.setModifiedTime(now);
        WxMpImportConfig mp=new WxMpImportConfig();mp.setUserType(type);mp.setTagId(tagId);mp.setImportBasicInfo(basic);mp.setImportAvatar(avatar);
        cfg.setLastWayConfig(JSONUtil.toJsonStr(mp));
        if(type==3)cfg.setRemark(AudienceImportStage.NON_REPLAYABLE);
        try(AudienceImportStage stage=new AudienceImportStage(cfg,silent)){
            Set<String> openIds=type==1?listAllOpenIds(service):listTagOpenIds(service,tagId);
            if(type==3){
                // Intersect complete tag membership with the persisted audience, never intersect individual pages.
                Set<String> prior=new HashSet<>();
                for(TPeopleData row:peopleDataMapper.selectByPeopleId(peopleId))prior.add(row.getPin());
                openIds.retainAll(prior);
            }
            for(String id:openIds){
                List<String> vars=getVarDatas(id,basic,avatar);
                stage.add(ImportByFile.dataRow(peopleId,vars.toArray(new String[0]),version,now));
            }
            if(type==3)stage.commitReplacementWithPreview();else stage.commit();
        }
    }
    private Set<String> listAllOpenIds(WxMpService service)throws WxErrorException {
        Set<String> ids=new LinkedHashSet<>(),cursors=new HashSet<>();
        String cursor=null;long expected=-1;
        do{
            WxMpUserList page=service.getUserService().userList(cursor);
            if(page==null)throw new IllegalStateException("公众号返回无效分页");
            if(expected<0)expected=page.getTotal();
            List<String> list=page.getOpenids();
            if(page.getCount()!=(list==null?0:list.size()))throw new IllegalStateException("公众号分页数量不一致");
            if(list!=null)for(String id:list)if(!ids.add(id))throw new IllegalStateException("公众号分页重复，无法确认完整名单");
            if(ids.size()>500000)throw new IllegalStateException("公众号名单超过安全导入上限");
            cursor=page.getNextOpenid();
            if(StringUtils.isNotBlank(cursor)&&!cursors.add(cursor))throw new IllegalStateException("公众号重复分页游标");
        }while(StringUtils.isNotBlank(cursor));
        if(expected!=ids.size())throw new IllegalStateException("公众号名单数量发生变化，请重试");
        return ids;
    }
    private Set<String> listTagOpenIds(WxMpService service,Long tagId)throws WxErrorException {
        if(tagId==null)throw new IllegalArgumentException("未选择标签");
        Set<String> ids=new LinkedHashSet<>(),cursors=new HashSet<>();
        String cursor="";
        do{
            WxTagListUser page=service.getUserTagService().tagListUser(tagId,cursor);
            if(page==null)throw new IllegalStateException("公众号返回无效标签分页");
            List<String> list=page.getData()==null?null:page.getData().getOpenidList();
            if(page.getCount()!=(list==null?0:list.size()))throw new IllegalStateException("公众号标签分页数量不一致");
            if(list!=null)for(String id:list)if(!ids.add(id))throw new IllegalStateException("公众号标签分页重复");
            if(ids.size()>500000)throw new IllegalStateException("公众号标签名单超过安全导入上限");
            cursor=page.getNextOpenid();
            if(StringUtils.isNotBlank(cursor)&&!cursors.add(cursor))throw new IllegalStateException("公众号重复标签分页游标");
        }while(StringUtils.isNotBlank(cursor));
        return ids;
    }

    @NotNull
    private List<String> getVarDatas(String openId, boolean importBasicInfo, boolean importAvatar) {
        List<String> vars=new ArrayList<>();vars.add(openId);
        if(!importBasicInfo&&!importAvatar)return vars;
        try{
            // Always query the selected account; the legacy global cache is not account-scoped.
            WxMpUser user=WxMpTemplateMsgSender.getWxMpService(tPeople.getAccountId()).getUserService().userInfo(openId);
            if(user==null)throw new IllegalStateException("公众号用户信息为空");
            if(importAvatar)vars.add(user.getHeadImgUrl()==null?"":user.getHeadImgUrl());
            if(importBasicInfo){
                vars.add(user.getNickname()==null?"":user.getNickname());vars.add("");vars.add("");
                vars.add(user.getSubscribeTime()==null?"":DateFormatUtils.format(user.getSubscribeTime()*1000,"yyyy-MM-dd HH:mm:ss"));
            }
            return vars;
        }catch(Exception ex){throw new IllegalStateException("公众号用户资料获取失败，未修改原人群",ex);}
    }
    public void getMpUserListByTag(Long tagId,boolean retain,boolean basic,boolean avatar)throws WxErrorException{
        refreshMp(retain?3:2,tagId,basic,avatar,false);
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
        panel2.setLayout(new GridLayoutManager(3, 1, new Insets(0, 0, 0, 0), -1, -1));
        panel1.add(panel2, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, null, null, null, 0, false));
        memberImportTagButton = new JButton();
        Font memberImportTagButtonFont = this.$$$getFont$$$(null, Font.PLAIN, -1, memberImportTagButton.getFont());
        if (memberImportTagButtonFont != null) memberImportTagButton.setFont(memberImportTagButtonFont);
        memberImportTagButton.setText("导入选择的标签分组-取并集");
        panel2.add(memberImportTagButton, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        memberImportTagRetainButton = new JButton();
        Font memberImportTagRetainButtonFont = this.$$$getFont$$$(null, Font.PLAIN, -1, memberImportTagRetainButton.getFont());
        if (memberImportTagRetainButtonFont != null)
            memberImportTagRetainButton.setFont(memberImportTagRetainButtonFont);
        memberImportTagRetainButton.setText("导入选择的标签分组-取交集");
        panel2.add(memberImportTagRetainButton, new GridConstraints(1, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        memberImportAllButton = new JButton();
        Font memberImportAllButtonFont = this.$$$getFont$$$(null, Font.PLAIN, -1, memberImportAllButton.getFont());
        if (memberImportAllButtonFont != null) memberImportAllButton.setFont(memberImportAllButtonFont);
        memberImportAllButton.setText("导入所有关注公众号的用户");
        panel2.add(memberImportAllButton, new GridConstraints(2, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, null, null, null, 0, false));
        final JPanel panel3 = new JPanel();
        panel3.setLayout(new GridLayoutManager(2, 3, new Insets(0, 0, 0, 0), -1, -1));
        contentPane.add(panel3, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, null, null, null, 0, false));
        importOptionPanel = new JPanel();
        importOptionPanel.setLayout(new GridLayoutManager(1, 5, new Insets(0, 0, 0, 0), -1, -1));
        panel3.add(importOptionPanel, new GridConstraints(1, 0, 1, 3, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, null, null, null, 0, false));
        importOptionOpenIdCheckBox = new JCheckBox();
        importOptionOpenIdCheckBox.setEnabled(false);
        importOptionOpenIdCheckBox.setSelected(true);
        importOptionOpenIdCheckBox.setText("openId");
        importOptionPanel.add(importOptionOpenIdCheckBox, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        final Spacer spacer1 = new Spacer();
        importOptionPanel.add(spacer1, new GridConstraints(0, 4, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_WANT_GROW, 1, null, null, null, 0, false));
        importOptionBasicInfoCheckBox = new JCheckBox();
        importOptionBasicInfoCheckBox.setText("昵称、性别等基本信息");
        importOptionBasicInfoCheckBox.setToolTipText("每获取一条信息会花费一次每日接口调用量");
        importOptionPanel.add(importOptionBasicInfoCheckBox, new GridConstraints(0, 1, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        importOptionAvatarCheckBox = new JCheckBox();
        importOptionAvatarCheckBox.setText("头像");
        importOptionAvatarCheckBox.setToolTipText("勾选会导致左侧列表甚至WePush变卡哦");
        importOptionPanel.add(importOptionAvatarCheckBox, new GridConstraints(0, 2, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        clearDbCacheButton = new JButton();
        clearDbCacheButton.setText("清空本地缓存");
        importOptionPanel.add(clearDbCacheButton, new GridConstraints(0, 3, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        memberImportTagComboBox = new JComboBox();
        final DefaultComboBoxModel defaultComboBoxModel1 = new DefaultComboBoxModel();
        memberImportTagComboBox.setModel(defaultComboBoxModel1);
        panel3.add(memberImportTagComboBox, new GridConstraints(0, 1, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, null, null, null, 0, false));
        memberImportTagFreshButton = new JButton();
        Font memberImportTagFreshButtonFont = this.$$$getFont$$$(null, Font.PLAIN, -1, memberImportTagFreshButton.getFont());
        if (memberImportTagFreshButtonFont != null) memberImportTagFreshButton.setFont(memberImportTagFreshButtonFont);
        memberImportTagFreshButton.setText("刷新");
        panel3.add(memberImportTagFreshButton, new GridConstraints(0, 2, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_HORIZONTAL, 1, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        final JLabel label1 = new JLabel();
        label1.setText("标签分组");
        panel3.add(label1, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_FIXED, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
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

    public void reImport() {
        TPeopleImportConfig cfg=AudienceImportStage.requireReplayable(peopleImportConfigMapper.selectByPeopleId(peopleId));
        WxMpImportConfig mp=WxMpImportConfig.fromReplayMetadata(cfg.getLastWayConfig());
        try {
            refreshMp(mp.getUserType(),mp.getTagId(),mp.isImportBasicInfo(),mp.isImportAvatar(),true);
        }catch(Exception ex){throw new IllegalStateException("公众号人群刷新失败，已取消本次执行",ex);}
        finally{dispose();}
    }
}
