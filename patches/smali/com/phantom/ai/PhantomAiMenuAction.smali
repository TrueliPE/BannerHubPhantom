.class public final Lcom/phantom/ai/PhantomAiMenuAction;
.super Ljava/lang/Object;
.implements Lkotlin/jvm/functions/Function1;

.field private final menu:Lcom/xj/landscape/launcher/ui/gamedetail/GameDetailSettingMenu;
.field private final game:Lcom/xj/common/service/bean/GameDetailEntity;

.method public constructor <init>(Lcom/xj/landscape/launcher/ui/gamedetail/GameDetailSettingMenu;Lcom/xj/common/service/bean/GameDetailEntity;)V
    .locals 0
    invoke-direct {p0}, Ljava/lang/Object;-><init>()V
    iput-object p1, p0, Lcom/phantom/ai/PhantomAiMenuAction;->menu:Lcom/xj/landscape/launcher/ui/gamedetail/GameDetailSettingMenu;
    iput-object p2, p0, Lcom/phantom/ai/PhantomAiMenuAction;->game:Lcom/xj/common/service/bean/GameDetailEntity;
    return-void
.end method

.method public invoke(Ljava/lang/Object;)Ljava/lang/Object;
    .locals 4
    iget-object v0, p0, Lcom/phantom/ai/PhantomAiMenuAction;->menu:Lcom/xj/landscape/launcher/ui/gamedetail/GameDetailSettingMenu;
    invoke-virtual {v0}, Lcom/xj/landscape/launcher/ui/gamedetail/GameDetailSettingMenu;->z()Landroidx/fragment/app/FragmentActivity;
    move-result-object v0
    iget-object v1, p0, Lcom/phantom/ai/PhantomAiMenuAction;->game:Lcom/xj/common/service/bean/GameDetailEntity;
    invoke-virtual {v1}, Lcom/xj/common/service/bean/GameDetailEntity;->getId()I
    move-result v2
    if-gtz v2, :server_id
    invoke-virtual {v1}, Lcom/xj/common/service/bean/GameDetailEntity;->getLocalGameId()Ljava/lang/String;
    move-result-object v2
    goto :resolved
    :server_id
    invoke-static {v2}, Ljava/lang/String;->valueOf(I)Ljava/lang/String;
    move-result-object v2
    :resolved
    invoke-virtual {v1}, Lcom/xj/common/service/bean/GameDetailEntity;->getName()Ljava/lang/String;
    move-result-object v3
    invoke-static {v0, v2, v3}, Lcom/phantom/ai/PhantomAiActivity;->launch(Landroid/content/Context;Ljava/lang/String;Ljava/lang/String;)V
    const/4 v0, 0x0
    return-object v0
.end method
