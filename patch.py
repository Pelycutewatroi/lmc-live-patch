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
