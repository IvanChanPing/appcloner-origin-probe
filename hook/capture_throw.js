'use strict';
// SCRIPTLOOKUP_OK: Frida native-hook; modeled on the repo's existing hook/bypass-trace.js + frida.re/docs
// (Interceptor.attach / Thread.backtrace / DebugSymbol are stable Frida APIs; __cxa_throw Itanium ABI).
//
// capture_throw.js — native capture of the App Cloner engine's throw (the 0x4e1f8e clone-crash trigger).
// Loaded ALONGSIDE bypass-trace.js by probe.yml (frida -l hook/bypass-trace.js -l hook/capture_throw.js).
// Logs to console -> captured in the frida.out artifact. Hooks __cxa_throw (libac_engine.so + 0x13b82e0) +
// __cxa_allocate_exception (0x13b80e0): prints the thrown C++ typeinfo name + a backtrace with engine-relative
// offsets (so the THROWING engine function is identified), and every RegisterNatives (decrypted name->entry).
// Purpose: find WHAT the engine throws and FROM WHERE at runtime, to pick the exact native no-op (ret@entry).
function w(s){try{console.log('[CXX '+Date.now()+'] '+s);}catch(e){}}
var ENG='libac_engine.so', THROW_OFF=0x13b82e0, ALLOC_OFF=0x13b80e0, done=false;
function cxxName(ti){try{var np=ti.add(Process.pointerSize).readPointer();var n=np.readCString();return n||'?';}catch(e){return 'rf:'+e;}}
function install(){
  if(done) return; var base=Process.findModuleByName(ENG)?.base; if(!base) return; done=true;
  w('base '+ENG+'='+base);
  Interceptor.attach(base.add(THROW_OFF),{onEnter:function(a){
    w('THROW tinfo='+cxxName(a[1])+' obj='+a[0]);
    try{var bt=Thread.backtrace(this.context,Backtracer.ACCURATE).slice(0,20).map(function(x){var d=DebugSymbol.fromAddress(x);var o='';try{o=' eng+'+x.sub(base);}catch(e){}return '  '+x+' '+d.moduleName+'!'+d.name+o;});w('bt\n'+bt.join('\n'));}catch(e){w('btfail '+e);}
  }});
  Interceptor.attach(base.add(ALLOC_OFF),{onEnter:function(a){w('ALLOC_EXC sz='+a[0]);}});
  w('hooked __cxa_throw@'+base.add(THROW_OFF));
}
try{['libart.so'].forEach(function(m){Process.getModuleByName(m).enumerateExports().forEach(function(e){if(e.name.indexOf('RegisterNatives')>=0){Interceptor.attach(e.address,{onEnter:function(a){try{var meth=a[2],cnt=a[3].toInt32();for(var i=0;i<cnt&&i<64;i++){var p=meth.add(i*Process.pointerSize*3);var nm=p.readPointer().readCString();var sg=p.add(Process.pointerSize).readPointer().readCString();var fn=p.add(Process.pointerSize*2).readPointer();w('REGNATIVE '+nm+' '+sg+' -> '+fn);}}catch(x){w('regnat '+x);}}});}});});}catch(e){w('rn '+e);}
var dl=Module.findGlobalExportByName('android_dlopen_ext');
if(dl)Interceptor.attach(dl,{onEnter:function(a){try{this.p=a[0].readCString();}catch(e){this.p=null;}},onLeave:function(){if(this.p&&this.p.indexOf(ENG)>=0)install();}});
var iv=setInterval(function(){install();if(done)clearInterval(iv);},150);
w('capture_throw.js loaded (waiting for '+ENG+')');
