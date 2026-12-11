/*
 * exit-tracer.js — Frida script for the App Cloner CLONE (com.applisto.appclonez).
 * The clone has NO real DexProtector (we replaced it), so Frida attaches with no -500 anti-frida kill.
 * Goal: find what terminates the process on the ~timer. Hooks EVERY termination path at once and prints
 * the native + Java backtrace of the caller: libc exit/_exit/exit_group/abort, kill/tgkill of self, and
 * the Java System.exit / Runtime.halt / Runtime.exit / Process.killProcess. Run via: frida -f <pkg> -l this.
 */
function nbt(ctx){ try { return Thread.backtrace(ctx, Backtracer.ACCURATE).map(DebugSymbol.fromAddress).join('\n    '); } catch(e){ return '<no native bt: '+e+'>'; } }
function jstack(){ try { var E=Java.use('java.lang.Exception'); var e=E.$new(); var s=e.getStackTrace(); var out=[]; for (var i=0;i<s.length;i++) out.push(s[i].toString()); e.$dispose(); return out.join('\n    '); } catch(e){ return '<no java stack: '+e+'>'; } }
// Version-robust global export lookup (Frida 17 removed static Module.findExportByName(null,...)).
function expfn(name){
  try { if (Module.getGlobalExportByName) return Module.getGlobalExportByName(name); } catch(e){}
  try { if (Module.findGlobalExportByName) return Module.findGlobalExportByName(name); } catch(e){}
  try { if (Module.findExportByName) { var p=Module.findExportByName(null,name)||Module.findExportByName('libc.so',name); if(p) return p; } } catch(e){}
  try { var m=Process.findModuleByName('libc.so'); if(m) return m.findExportByName(name); } catch(e){}
  return null;
}

['exit','_exit','exit_group','abort','raise'].forEach(function(name){
  var p = expfn(name);
  if (p) { Interceptor.attach(p, { onEnter: function(args){
    var code = (name==='abort')?'':args[0].toInt32();
    send('EXITTRACE ### libc '+name+'('+code+') ###');
    send('EXITTRACE NATIVE:\n    '+nbt(this.context));
    try { if (Java.available) Java.perform(function(){ send('EXITTRACE JAVA:\n    '+jstack()); }); } catch(e){ send('EXITTRACE JAVA-ERR '+e); }
  }}); send('EXITTRACE hooked libc '+name); }
  else send('EXITTRACE libc '+name+' not found');
});

['kill','tgkill','pthread_kill'].forEach(function(name){
  var p = expfn(name);
  if (p) { Interceptor.attach(p, { onEnter: function(args){
    try {
      var tgt, sig;
      if (name==='kill') { tgt=args[0].toInt32(); sig=args[1].toInt32(); }
      else if (name==='tgkill') { tgt=args[0].toInt32(); sig=args[2].toInt32(); }
      else { tgt=Process.id; sig=args[1].toInt32(); } // pthread_kill(thread, sig) — always this process
      if (tgt===Process.id || tgt===0 || tgt===-1) {
        send('EXITTRACE ### '+name+'(tgt='+tgt+', sig='+sig+') SELF ###');
        send('EXITTRACE NATIVE:\n    '+nbt(this.context));
        try { if (Java.available) Java.perform(function(){ send('EXITTRACE JAVA:\n    '+jstack()); }); } catch(e){}
      }
    } catch(e){}
  }}); send('EXITTRACE hooked '+name); }
  else send('EXITTRACE '+name+' not found');
});

Java.perform(function(){
  function hook(cls, meth, fmt){ try { var C=Java.use(cls); C[meth].overloads.forEach(function(ov){ ov.implementation=function(){ var a=Array.prototype.slice.call(arguments); send('EXITTRACE ### '+cls+'.'+meth+'('+a.join(',')+') ###\nEXITTRACE JAVA:\n    '+jstack()); return ov.apply(this,arguments); }; }); send('EXITTRACE hooked '+cls+'.'+meth); } catch(e){ send('EXITTRACE hook-fail '+cls+'.'+meth+' '+e); } }
  hook('java.lang.System','exit');
  hook('java.lang.Runtime','halt');
  hook('java.lang.Runtime','exit');
  hook('android.os.Process','killProcess');
  hook('android.os.Process','sendSignal');
  send('EXITTRACE installed (clone exit tracer)');
});
