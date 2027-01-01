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
# Read camera-owned images while the reader lock still protects their planes.
# Codec input buffers created elsewhere in LMC are not preview frames.
replace('smali_classes2/lvg', 'invoke-direct {v2, v1}, Llve;-><init>(Landroid/media/Image;)V',
        '''invoke-direct {v2, v1}, Llve;-><init>(Landroid/media/Image;)V
    invoke-static {v1}, Llive/Live;->image(Landroid/media/Image;)V''',2)
hook('smali_classes2/com/Helper','sput-object p0, Lcom/Helper;->sModeTo:Ljrl;',
     '''sget-object v0, Ljrl;->b:Ljrl;
    if-ne p0, v0, :live_other_mode
    const/4 v0, 0x1
    goto :live_mode
    :live_other_mode
    const/4 v0, 0x0
    :live_mode
    sput-boolean v0, Llive/Live;->photoMode:Z
    sget-object v0, Ljrl;->c:Ljrl;
    if-ne p0, v0, :live_not_video
    const/4 v0, 0x1
    goto :live_check_video
    :live_not_video
    const/4 v0, 0x0
    :live_check_video
    invoke-static {v0}, Llive/Live;->videoMode(Z)V''')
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
luu=root/'smali_classes2/luu.smali'
text=luu.read_text()
for name,arg in (('capture','Landroid/hardware/camera2/CaptureRequest;'),('captureBurst','Ljava/util/List;')):
    call=f'invoke-virtual {{v0, p1, v1, p3}}, Landroid/hardware/camera2/CameraCaptureSession;->{name}({arg}'
    assert text.count(call)==1,name
    text=text.replace(call,'invoke-static {v0}, Llive/Preview;->beforeCapture(Landroid/hardware/camera2/CameraCaptureSession;)V\n\n    '+call)
luu.write_text(text)
hook('smali_classes2/luz', '.field public final a:Landroid/hardware/camera2/CaptureRequest$Builder;',
     '.field public liveCamera:Ljava/lang/String;')
hook('smali_classes3/luw',
     'invoke-direct {v0, p1}, Lluz;-><init>(Landroid/hardware/camera2/CaptureRequest$Builder;)V',
     '''invoke-virtual {v1}, Landroid/hardware/camera2/CameraDevice;->getId()Ljava/lang/String;
    move-result-object v2
    iput-object v2, v0, Lluz;->liveCamera:Ljava/lang/String;''')

# Use the same factory as the Video module for session parameters and repeating
# requests. Fall back via LMC's original template if the camera rejects RECORD.
hook('smali_classes2/luz', '.field public liveCamera:Ljava/lang/String;',
     '.field public liveRecord:Z')
with (root/'smali_classes2/ltn.smali').open('a') as f:
 f.write('''
.method public static livePreview(Llzp;I)Lluz;
    .locals 2
    sget-object v0, Lcom/Helper;->sModeTo:Ljrl;
    sget-object v1, Ljrl;->b:Ljrl;
    if-ne v0, v1, :original
    invoke-static {p1}, Llive/Live;->previewTemplate(I)I
    move-result v0
    if-eq v0, p1, :original
    :try_start_record
    invoke-interface {p0, v0}, Llzp;->h(I)Lluz;
    move-result-object v0
    :try_end_record
    .catch Lllv; {:try_start_record .. :try_end_record} :rejected
    const/4 v1, 0x1
    iput-boolean v1, v0, Lluz;->liveRecord:Z
    return-object v0
    :rejected
    move-exception v0
    :original
    invoke-interface {p0, p1}, Llzp;->h(I)Lluz;
    move-result-object v0
    return-object v0
.end method

.method public final liveRepeating(Lltm;)Lluz;
    .locals 1
    iget-object v0, p0, Lltn;->a:Llzo;
    invoke-interface {v0}, Llzo;->a()Llzp;
    move-result-object v0
    iget p1, p1, Lltm;->a:I
    invoke-static {v0, p1}, Lltn;->livePreview(Llzp;I)Lluz;
    move-result-object v0
    return-object v0
.end method
''')
replace('smali_classes2/lsf','invoke-interface {p1, p4}, Llzp;->h(I)Lluz;',
        'invoke-static {p1, p4}, Lltn;->livePreview(Llzp;I)Lluz;')
replace('smali_classes3/ltt','''invoke-interface {v3, p1}, Llte;->c(Lltm;)Lluz;

    move-result-object v3''','''if-eqz p4, :live_original_builder
    instance-of v6, v3, Lltn;
    if-eqz v6, :live_original_builder
    check-cast v3, Lltn;
    invoke-virtual {v3, p1}, Lltn;->liveRepeating(Lltm;)Lluz;
    move-result-object v3
    goto :live_builder_ready
    :live_original_builder
    invoke-interface {v3, p1}, Llte;->c(Lltm;)Lluz;
    move-result-object v3
    :live_builder_ready''')
hook('smali_classes2/lsf','invoke-virtual {p4}, Lluz;->a()Llzq;',
     '''iget-boolean v1, p4, Lluz;->liveRecord:Z
    if-eqz v1, :live_session_done
    iget-object v1, p4, Lluz;->a:Landroid/hardware/camera2/CaptureRequest$Builder;
    iget-object v2, p4, Lluz;->liveCamera:Ljava/lang/String;
    const/4 v4, 0x1
    invoke-static {v1, v2, v4}, Llive/Live;->preview(Landroid/hardware/camera2/CaptureRequest$Builder;Ljava/lang/String;Z)V
    :live_session_done''',True)
hook('smali_classes3/ltt','invoke-virtual {v3}, Lluz;->a()Llzq;',
     '''iget-object v6, v3, Lluz;->a:Landroid/hardware/camera2/CaptureRequest$Builder;
    iget-object v7, v3, Lluz;->liveCamera:Ljava/lang/String;
    iget-boolean v8, v3, Lluz;->liveRecord:Z
    invoke-static {v6, v7, v8}, Llive/Live;->repeating(Landroid/hardware/camera2/CaptureRequest$Builder;Ljava/lang/String;Z)V''',True)

# Verify the Video reference and the two insertion points on the decoded R18 build.
for name in ('clp', 'clx'):
 video=(root/f'smali/{name}.smali').read_text()
 assert re.search(r'const/4 (v\d+), 0x3\s+invoke-direct \{v\d+, \1, v\d+\}, Llnt;-><init>\(ILjava/util/List;\)V',video)
processor=(root/'smali_classes3/ltt.smali').read_text()
assert processor.count('->liveRepeating(')==1
assert processor.index('if-eqz p4, :live_original_builder')<processor.index('->liveRepeating(')<processor.index('->addTarget(')
assert processor.index('->addTarget(')<processor.index('Llive/Live;->repeating(')<processor.index('Lluz;->a()Llzq;')
print('Video template reference, session and repeating hooks OK')

# Only the standard repeating path can carry this plan. All surfaces are still
# registered and LMC's normal single and burst capture APIs are unchanged.
for owner in ('luz','luy'):
 hook('smali_classes2/'+owner,'# instance fields','.field public livePlan:Llive/Preview;')
hook('smali_classes2/ltn',
     '''invoke-static {v0, p1}, Lltn;->livePreview(Llzp;I)Lluz;
    move-result-object v0''',
     '''iget-boolean p1, v0, Lluz;->liveRecord:Z
    invoke-static {p1}, Llive/Live;->wantPlan(Z)Z
    move-result p1
    if-eqz p1, :live_no_plan
    iget-object p1, v0, Lluz;->a:Landroid/hardware/camera2/CaptureRequest$Builder;
    invoke-static {p1}, Llive/Live;->planned(Landroid/hardware/camera2/CaptureRequest$Builder;)V
    new-instance p1, Llive/Preview;
    invoke-direct {p1}, Llive/Preview;-><init>()V
    iput-object p1, v0, Lluz;->livePlan:Llive/Preview;
    :live_no_plan''')

# v7 is the same Llui that provided the validated Surface v8. Llnz.e is
# imageFormat, independent of lens, stream ID, dimensions or target order.
hook('smali_classes3/ltt',
     'invoke-interface {v9, v8, v7}, Ljava/util/Map;->put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;',
     '''iget-object v9, v3, Lluz;->livePlan:Llive/Preview;
    if-eqz v9, :live_next_target
    check-cast v7, Llui;
    iget-object v10, v7, Llui;->h:Llnz;
    if-eqz v10, :live_next_target
    iget v10, v10, Llnz;->e:I
    invoke-virtual {v9, v8, v10}, Llive/Preview;->target(Landroid/view/Surface;I)V
    :live_next_target''')
hook('smali_classes2/luz',
     'invoke-direct {v0, v1}, Lluy;-><init>(Landroid/hardware/camera2/CaptureRequest;)V',
     '''iget-object v1, p0, Lluz;->livePlan:Llive/Preview;
    if-eqz v1, :live_full_only
    iput-object v1, v0, Lluy;->livePlan:Llive/Preview;
    iget-object p0, p0, Lluz;->a:Landroid/hardware/camera2/CaptureRequest$Builder;
    invoke-virtual {v1, p0}, Llive/Preview;->prepare(Landroid/hardware/camera2/CaptureRequest$Builder;)V
    :live_full_only''')
driver='smali_classes2/luu'
header='.method public final g(Llzq;Llts;Landroid/os/Handler;)I'
before=(root/(driver+'.smali')).read_text().split(header)[0]
replace(driver,header+'\n    .locals 2',header+'''
    .locals 3

    const/4 v2, 0x0
    instance-of v0, p1, Lluy;
    if-eqz v0, :live_submit
    move-object v0, p1
    check-cast v0, Lluy;
    iget-object v2, v0, Lluy;->livePlan:Llive/Preview;
    :live_submit''')
signature='(Landroid/hardware/camera2/CaptureRequest;Landroid/hardware/camera2/CameraCaptureSession$CaptureCallback;Landroid/os/Handler;)I'
replace(driver,'invoke-virtual {v0, p1, v1, p3}, Landroid/hardware/camera2/CameraCaptureSession;->setRepeatingRequest'+signature,
        'invoke-static {v2, v0, p1, v1, p3}, Llive/Preview;->submit(Llive/Preview;Landroid/hardware/camera2/CameraCaptureSession;'+signature[1:])
after=(root/(driver+'.smali')).read_text().split(header)[0]
assert before==after and '->captureBurst(' in after and '->capture(' in after
assert '->getTag()' in (root/'smali_classes2/luy.smali').read_text()
assert '->b()Ljava/lang/Object;' in processor.split('.method public static b(Llzq;)')[1].split('.end method')[0]
assert '", imageFormat="' in (root/'smali_classes2/lnz.smali').read_text()
print('RAW plan on repeating only, original single and burst capture OK')
