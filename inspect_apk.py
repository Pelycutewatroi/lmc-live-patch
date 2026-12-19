import shutil, pathlib
root=pathlib.Path('decoded')
for item in ['AndroidManifest.xml','apktool.yml','res/values','res/xml','res/layout',*[p.name for p in root.glob('smali*')]]:
 src=root/item
 if not src.exists(): continue
 dst=pathlib.Path('private')/item
 dst.parent.mkdir(parents=True,exist_ok=True)
 if src.is_dir(): shutil.copytree(src,dst)
 else: shutil.copy(src,dst)
