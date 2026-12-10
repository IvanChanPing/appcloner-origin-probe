'use strict';
// logs to console only -> captured by the CI as the frida.out artifact (no external sink).
function up(s){try{console.log('[P '+Date.now()+'] '+s);}catch(e){}}
function stk(){try{throw new Error();}catch(e){return e.stack.split('\n').slice(2,8).join(' | ');}}
Java.perform(function(){
 var FORCE_PASS=true;
 var realBuild={FINGERPRINT:'google/raven/raven:14/UQ1A.240205.004/11269751:user/release-keys',
  MODEL:'Pixel 6 Pro',MANUFACTURER:'Google',BRAND:'google',PRODUCT:'raven',DEVICE:'raven',
  HARDWARE:'raven',BOARD:'raven',BOOTLOADER:'slider-1.2',HOST:'abfarm',TAGS:'release-keys',TYPE:'user'};
 try{var B=Java.use('android.os.Build');for(var k in realBuild){try{B[k].value=realBuild[k];}catch(e){}}}catch(e){up('Build spoof '+e);}
 try{var SP=Java.use('android.os.SystemProperties');
  var liars={'ro.kernel.qemu':'0','ro.hardware':'raven','ro.product.model':'Pixel 6 Pro','ro.product.name':'raven',
   'ro.product.device':'raven','ro.bootloader':'slider-1.2','init.svc.qemud':'','ro.kernel.android.qemud':'',
   'qemu.hw.mainkeys':'','ro.boot.hardware':'raven','ro.product.manufacturer':'Google'};
  SP.get.overload('java.lang.String').implementation=function(k){var v=this.get(k);if(liars.hasOwnProperty(k)){up('prop '+k+' spoof');return liars[k];}return v;};
  SP.get.overload('java.lang.String','java.lang.String').implementation=function(k,d){if(liars.hasOwnProperty(k)){return liars[k];}return this.get(k,d);};
 }catch(e){up('SystemProperties '+e);}
 try{var F=Java.use('java.io.File');var bad=['qemu','goldfish','ranchu','qemud','genyd','qemu_trace','vbox'];
  F.exists.implementation=function(){var p=this.getAbsolutePath();for(var i=0;i<bad.length;i++){if(p.indexOf(bad[i])>=0){up('File.exists '+p+' false');return false;}}return this.exists();};
 }catch(e){up('File.exists '+e);}
 try{var TM=Java.use('android.telephony.TelephonyManager');
  try{TM.getNetworkOperatorName.implementation=function(){return 'Verizon';};}catch(e){}
  try{TM.getSimSerialNumber.implementation=function(){return '8914800000123456789';};}catch(e){}
 }catch(e){up('TM '+e);}
 try{var PM=Java.use('android.app.ApplicationPackageManager');
  PM.getPackageInfo.overload('java.lang.String','int').implementation=function(p,f){up('getPackageInfo '+p+' flags='+f+' @ '+stk());return this.getPackageInfo(p,f);};
 }catch(e){}
 try{var Sig=Java.use('android.content.pm.Signature');Sig.toByteArray.implementation=function(){up('Signature.toByteArray @ '+stk());return this.toByteArray();};}catch(e){}
 try{var Ar=Java.use('java.util.Arrays');Ar.equals.overload('[B','[B').implementation=function(a,b){var r=this.equals(a,b);if(!r){up('Arrays.equals FALSE candidate @ '+stk());if(FORCE_PASS){return true;}}return r;};}catch(e){}
 try{var V3=Java.use('android.util.apk.ApkSignatureSchemeV3Verifier');V3.verify.overload('android.util.jar.StrictJarFile','java.util.List','boolean').implementation=function(a,b,c){up('V3Verifier.verify @ '+stk());return this.verify(a,b,c);};}catch(e){}
 try{var M=Java.use('java.lang.reflect.Method');M.invoke.implementation=function(r,a){try{var n=this.getName();if(n.length>40)up('Method.invoke '+this.getDeclaringClass().getName().slice(0,40)+'.'+n.slice(0,30)+' @ '+stk());}catch(e){}return this.invoke(r,a);};}catch(e){}
 try{var T=Java.use('java.lang.Thread');T.start.implementation=function(){up('Thread.start '+this.getName());return this.start();};}catch(e){}
 up('=== origin-probe hooks installed FORCE_PASS='+FORCE_PASS+' ===');
});
