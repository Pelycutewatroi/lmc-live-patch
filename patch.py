from pathlib import Path
import re
root=Path('decoded')
def replace(file,needle,code,count=1):
 p=root/(file+'.smali')
 s=p.read_text()
 assert s.count(needle)==count,(file,needle,s.count(needle))
 p.write_text(s.replace(needle,code))
 print('Patched',file,count)
def hook(file,needle,code,before=False):
 replace(file,needle,(code+'\n\n    '+needle) if before else (needle+'\n\n    '+code))
act='smali/com/google/android/apps/camera/legacy/app/activity/main/CameraActivity'
hook(act,'invoke-super {p0}, Letd;->onResume()V','invoke-static/range {p0 .. p0}, Llive/Live;->resume(Landroid/app/Activity;)V')
hook('smali/etd','invoke-super {p0}, Lfio;->onPause()V','invoke-static/range {p0 .. p0}, Llive/Live;->pause(Landroid/app/Activity;)V',True)
hook('smali/com/google/android/apps/camera/ui/shutterbutton/ShutterButton','invoke-interface {v1}, Ljli;->onShutterButtonClick()V','invoke-static {}, Llive/Live;->click()V',True)
hook('smali_classes2/lut','.method public final onCaptureStarted(Landroid/hardware/camera2/CameraCaptureSession;Landroid/hardware/camera2/CaptureRequest;JJ)V\n    .locals 9','invoke-static/range {p1 .. p4}, Llive/Live;->capture(Landroid/hardware/camera2/CameraCaptureSession;Landroid/hardware/camera2/CaptureRequest;J)V')
hook('smali_classes2/lve','iput-object p1, p0, Llve;->e:Landroid/media/Image;','invoke-static/range {p1 .. p1}, Llive/Live;->image(Landroid/media/Image;)V')
hook('smali_classes2/mby','invoke-static {v4}, Landroid/content/ContentProviderOperation;->newUpdate(Landroid/net/Uri;)Landroid/content/ContentProviderOperation$Builder;','invoke-static {v4, v7}, Llive/Live;->publish(Landroid/net/Uri;Ljava/lang/String;)Ljava/lang/String;\n\n    move-result-object v7',True)
hook('smali_classes2/mbv','invoke-virtual {v7, v9}, Ljava/io/File;->renameTo(Ljava/io/File;)Z','invoke-static {v7, v9}, Llive/Live;->file(Ljava/io/File;Ljava/io/File;)Ljava/io/File;\n\n    move-result-object v9',True)
p=root/'smali_classes3/ikv.smali'
s=p.read_text()
s=s[:s.index('    const-string v12, "pref_date_key"')]+'    const-string v4, "yyyyMMdd_HHmmss_SSS"\n\n'+s[s.index('    invoke-direct {v2, v4, v3}, Ljava/text/SimpleDateFormat;'):]
s=s[:s.index('    const-string v1, "prefix_key"')]+s[s.index('    const-string v1, "_PXL_"'):]
p.write_text(s)

# Apply preferences before the camera session chooses its streams.
hook('smali/com/google/android/apps/camera/legacy/app/app/CameraApp',
     'invoke-super {p0}, Lfip;->onCreate()V',
     'invoke-static {p0}, Llive/Live;->init(Landroid/content/Context;)V')
# This provider creates the Motion Photo input. The full-resolution still input is separate.
replace('smali/gcp', '''new-instance v9, Llwp;

    invoke-direct {v9, v5, v0}, Llwp;-><init>(ILlig;)V

    invoke-interface {v1}, Llvp;->i()Llvs;

    move-result-object v8''', '''invoke-interface {v1}, Llvp;->i()Llvs;

    move-result-object v8

    iget-object v9, v8, Llvs;->a:Ljava/lang/String;
    iget v10, v0, Llig;->a:I
    iget v11, v0, Llig;->b:I
    invoke-static {v9, v5, v10, v11}, Llive/Live;->motionSize(Ljava/lang/String;III)Landroid/util/Size;
    move-result-object v9
    if-eqz v9, :live_keep_size
    invoke-virtual {v9}, Landroid/util/Size;->getWidth()I
    move-result v10
    invoke-virtual {v9}, Landroid/util/Size;->getHeight()I
    move-result v11
    invoke-static {v10, v11}, Llig;->h(II)Llig;
    move-result-object v0
    :live_keep_size
    new-instance v9, Llwp;
    invoke-direct {v9, v5, v0}, Llwp;-><init>(ILlig;)V''')
hook('smali_classes2/lut',
     '.method public final onCaptureCompleted(Landroid/hardware/camera2/CameraCaptureSession;Landroid/hardware/camera2/CaptureRequest;Landroid/hardware/camera2/TotalCaptureResult;)V\n    .locals 4',
     'invoke-static/range {p3 .. p3}, Llive/Live;->focus(Landroid/hardware/camera2/TotalCaptureResult;)V')

# Carry the real camera ID to the final builder, including session parameters.
hook('smali_classes2/luz', '.field public final a:Landroid/hardware/camera2/CaptureRequest$Builder;',
     '.field public liveCamera:Ljava/lang/String;')
hook('smali_classes3/luw',
     'invoke-direct {v0, p1}, Lluz;-><init>(Landroid/hardware/camera2/CaptureRequest$Builder;)V',
     '''invoke-virtual {v1}, Landroid/hardware/camera2/CameraDevice;->getId()Ljava/lang/String;
    move-result-object v2
    iput-object v2, v0, Lluz;->liveCamera:Ljava/lang/String;''')

# Only the Camera module. Keep video, night, portrait, single captures and bursts intact.
hook('smali_classes2/lsf','invoke-virtual {p4}, Lluz;->a()Llzq;',
     '''sget-object v1, Lcom/Helper;->sModeTo:Ljrl;
    sget-object v2, Ljrl;->b:Ljrl;
    if-ne v1, v2, :live_session_done
    iget-object v1, p4, Lluz;->a:Landroid/hardware/camera2/CaptureRequest$Builder;
    iget-object v2, p4, Lluz;->liveCamera:Ljava/lang/String;
    const/4 v4, 0x1
    invoke-static {v1, v2, v4}, Llive/Live;->preview(Landroid/hardware/camera2/CaptureRequest$Builder;Ljava/lang/String;Z)V
    :live_session_done''',True)
hook('smali_classes3/ltt','invoke-virtual {v3}, Lluz;->a()Llzq;',
     '''if-eqz p4, :live_preview_done
    sget-object v6, Lcom/Helper;->sModeTo:Ljrl;
    sget-object v7, Ljrl;->b:Ljrl;
    if-ne v6, v7, :live_preview_done
    iget-object v6, v3, Lluz;->a:Landroid/hardware/camera2/CaptureRequest$Builder;
    iget-object v7, v3, Lluz;->liveCamera:Ljava/lang/String;
    const/4 v8, 0x0
    invoke-static {v6, v7, v8}, Llive/Live;->preview(Landroid/hardware/camera2/CaptureRequest$Builder;Ljava/lang/String;Z)V
    :live_preview_done''',True)
