.class public final Lcom/xj/landscape/launcher/launcher/strategy/InstalledAppLaunchStrategy;
.super Ljava/lang/Object;
.implements Lcom/xj/launch/strategy/api/LaunchStrategy;

.method public constructor <init>()V
    .locals 0
    invoke-direct {p0}, Ljava/lang/Object;-><init>()V
    return-void
.end method

# Shared by AppLauncher.v so every package launch has the same failure contract.
.method public static launch(Landroid/content/Context;Ljava/lang/String;)Lcom/xj/launch/strategy/api/LaunchResult;
    .locals 3

    if-eqz p1, :invalid_package
    invoke-virtual {p1}, Ljava/lang/String;->isEmpty()Z
    move-result v0
    if-nez v0, :invalid_package

    :try_start
    invoke-virtual {p0}, Landroid/content/Context;->getPackageManager()Landroid/content/pm/PackageManager;
    move-result-object v0
    invoke-virtual {v0, p1}, Landroid/content/pm/PackageManager;->getLaunchIntentForPackage(Ljava/lang/String;)Landroid/content/Intent;
    move-result-object v0
    if-eqz v0, :missing_activity

    # The caller can be either an Activity or the application context.
    const/high16 v1, 0x10000000
    invoke-virtual {v0, v1}, Landroid/content/Intent;->addFlags(I)Landroid/content/Intent;
    invoke-virtual {p0, v0}, Landroid/content/Context;->startActivity(Landroid/content/Intent;)V
    :try_end
    .catch Landroid/content/ActivityNotFoundException; {:try_start .. :try_end} :launch_error
    .catch Ljava/lang/SecurityException; {:try_start .. :try_end} :launch_error

    new-instance v0, Lcom/xj/launch/strategy/api/LaunchResult$Success;
    sget-object v1, Lkotlin/Unit;->a:Lkotlin/Unit;
    invoke-direct {v0, v1}, Lcom/xj/launch/strategy/api/LaunchResult$Success;-><init>(Ljava/lang/Object;)V
    return-object v0

    :invalid_package
    new-instance v1, Ljava/lang/IllegalArgumentException;
    const-string v2, "Android package name is empty"
    invoke-direct {v1, v2}, Ljava/lang/IllegalArgumentException;-><init>(Ljava/lang/String;)V
    goto :failure

    :missing_activity
    new-instance v1, Landroid/content/ActivityNotFoundException;
    const-string v2, "Android app is not installed, is disabled, or has no launcher activity"
    invoke-direct {v1, v2}, Landroid/content/ActivityNotFoundException;-><init>(Ljava/lang/String;)V
    goto :failure

    :launch_error
    move-exception v1

    :failure
    new-instance v0, Lcom/xj/launch/strategy/api/LaunchResult$Failure;
    invoke-direct {v0, v1}, Lcom/xj/launch/strategy/api/LaunchResult$Failure;-><init>(Ljava/lang/Exception;)V
    return-object v0
.end method

.method public a(Lcom/xj/launch/strategy/api/LauncherConfig;)Lcom/xj/launch/strategy/api/LaunchResult;
    .locals 3

    invoke-static {}, Lcom/blankj/utilcode/util/Utils;->a()Landroid/app/Application;
    move-result-object v0
    invoke-virtual {p1}, Lcom/xj/launch/strategy/api/LauncherConfig;->j()Ljava/lang/String;
    move-result-object v1
    invoke-virtual {p1}, Lcom/xj/launch/strategy/api/LauncherConfig;->g()Ljava/lang/String;
    move-result-object v2
    invoke-static {v0, v1, v2}, Lcom/xj/landscape/launcher/launcher/strategy/InstalledAppLaunchStrategy;->launchWithHistory(Landroid/content/Context;Ljava/lang/String;Ljava/lang/String;)Lcom/xj/launch/strategy/api/LaunchResult;
    move-result-object v0
    return-object v0
.end method

# The home library stores the package and display name, but no startup params.
.method public static launchFromLibrary(Lcom/xj/common/data/table/GameLibraryTable;)Lcom/xj/launch/strategy/api/LaunchResult;
    .locals 4

    invoke-static {}, Lcom/blankj/utilcode/util/Utils;->a()Landroid/app/Application;
    move-result-object v0
    invoke-virtual {p0}, Lcom/xj/common/data/table/GameLibraryTable;->getPackageName()Ljava/lang/String;
    move-result-object v1
    sget-object v2, Lcom/xj/common/http/GsonConverter;->c:Lcom/xj/common/http/GsonConverter$Companion;
    invoke-virtual {v2}, Lcom/xj/common/http/GsonConverter$Companion;->a()Lcom/google/gson/Gson;
    move-result-object v2
    invoke-virtual {p0}, Lcom/xj/common/data/table/GameLibraryTable;->getData()Ljava/lang/String;
    move-result-object v3
    const-class p0, Lcom/xj/common/service/bean/GameDetailEntity;
    invoke-virtual {v2, v3, p0}, Lcom/google/gson/Gson;->fromJson(Ljava/lang/String;Ljava/lang/Class;)Ljava/lang/Object;
    move-result-object v2
    check-cast v2, Lcom/xj/common/service/bean/GameDetailEntity;
    invoke-virtual {v2}, Lcom/xj/common/service/bean/GameDetailEntity;->getName()Ljava/lang/String;
    move-result-object v2
    invoke-static {v0, v1, v2}, Lcom/xj/landscape/launcher/launcher/strategy/InstalledAppLaunchStrategy;->launchWithHistory(Landroid/content/Context;Ljava/lang/String;Ljava/lang/String;)Lcom/xj/launch/strategy/api/LaunchResult;
    move-result-object v0
    return-object v0
.end method

.method private static launchWithHistory(Landroid/content/Context;Ljava/lang/String;Ljava/lang/String;)Lcom/xj/launch/strategy/api/LaunchResult;
    .locals 4

    move-object v0, p0
    invoke-static {p0, p1}, Lcom/xj/landscape/launcher/launcher/strategy/InstalledAppLaunchStrategy;->launch(Landroid/content/Context;Ljava/lang/String;)Lcom/xj/launch/strategy/api/LaunchResult;
    move-result-object v1

    instance-of v2, v1, Lcom/xj/launch/strategy/api/LaunchResult$Success;
    if-eqz v2, :show_error

    # Keep library play-history notifications, without switching controller modes.
    new-instance v0, Lcom/xj/landscape/launcher/event/SendStartGameEvent;
    move-object v2, p2
    const-string v3, "hid"
    invoke-direct {v0, v2, v3}, Lcom/xj/landscape/launcher/event/SendStartGameEvent;-><init>(Ljava/lang/String;Ljava/lang/String;)V
    const/4 v2, 0x0
    const/4 v3, 0x2
    invoke-static {v0, v2, v3, v2}, Lcom/drake/channel/ChannelKt;->c(Ljava/lang/Object;Ljava/lang/String;ILjava/lang/Object;)Lkotlinx/coroutines/Job;
    return-object v1

    :show_error
    move-object v2, v1
    check-cast v2, Lcom/xj/launch/strategy/api/LaunchResult$Failure;
    invoke-virtual {v2}, Lcom/xj/launch/strategy/api/LaunchResult$Failure;->a()Ljava/lang/Exception;
    move-result-object v2
    invoke-virtual {v2}, Ljava/lang/Exception;->toString()Ljava/lang/String;
    move-result-object v2
    const-string v3, "PhantomAndroidLauncher"
    invoke-static {v3, v2}, Landroid/util/Log;->w(Ljava/lang/String;Ljava/lang/String;)I
    const/4 v3, 0x1
    invoke-static {v0, v2, v3}, Landroid/widget/Toast;->makeText(Landroid/content/Context;Ljava/lang/CharSequence;I)Landroid/widget/Toast;
    move-result-object v0
    invoke-virtual {v0}, Landroid/widget/Toast;->show()V
    return-object v1
.end method
