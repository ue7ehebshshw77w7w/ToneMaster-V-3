package com.gininda.tonemaster

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import java.util.concurrent.ExecutorService
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private const val TM_URL="https://xgxkdyaorhgrisrawxhu.supabase.co"
private const val TM_PUBLIC_KEY="sb_publishable_PD4roiPYCa0MPHaLCU3dOQ_YN8E5bo1"

internal object TmSession {
 private const val PREF="tm_cloud_auth"
 private const val ITEM="session"
 private const val ALIAS="gininda.tonemaster.auth.v1"
 private fun key():SecretKey {
  val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
  (ks.getKey(ALIAS,null) as? SecretKey)?.let{return it}
  val kg=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore")
  kg.init(KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
   .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
  return kg.generateKey()
 }
 fun save(ctx:Context,j:JSONObject){
  val c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.ENCRYPT_MODE,key())
  val bytes=c.iv+c.doFinal(j.toString().toByteArray())
  ctx.getSharedPreferences(PREF,0).edit().putString(ITEM,Base64.encodeToString(bytes,Base64.NO_WRAP)).apply()
 }
 fun get(ctx:Context):JSONObject? {
  return try {
   val raw=ctx.getSharedPreferences(PREF,0).getString(ITEM,null) ?: return null
   val b=Base64.decode(raw,Base64.NO_WRAP);val c=Cipher.getInstance("AES/GCM/NoPadding")
   c.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,b.copyOfRange(0,12)))
   JSONObject(String(c.doFinal(b.copyOfRange(12,b.size))))
  } catch(_:Exception) { clear(ctx); null }
 }
 fun clear(ctx:Context){ctx.getSharedPreferences(PREF,0).edit().clear().apply()}
}

internal data class TmHttp(val ok:Boolean,val status:Int,val json:JSONObject,val error:String)
internal object TmApi {
 fun call(path:String,method:String="GET",body:JSONObject?=null,token:String?=null):TmHttp {
  var conn:HttpURLConnection?=null
  return try{
   conn=URL("$TM_URL/$path").openConnection() as HttpURLConnection
   conn.requestMethod=method;conn.connectTimeout=12000;conn.readTimeout=15000
   conn.setRequestProperty("apikey",TM_PUBLIC_KEY)
   conn.setRequestProperty("Authorization","Bearer ${token?:TM_PUBLIC_KEY}")
   conn.setRequestProperty("Content-Type","application/json");conn.setRequestProperty("Accept","application/json")
   if(body!=null){conn.doOutput=true;conn.outputStream.use{it.write(body.toString().toByteArray())}}
   val status=conn.responseCode;val stream=if(status in 200..299)conn.inputStream else conn.errorStream
   val text=stream?.use{BufferedReader(InputStreamReader(it)).readText()}.orEmpty()
   val json=try{JSONObject(text)}catch(_:Exception){JSONObject()}
   val error=json.optString("msg").ifBlank{json.optString("message").ifBlank{json.optString("error_description").ifBlank{"Request failed ($status)"}}}
   TmHttp(status in 200..299,status,json,error)
  }catch(e:Exception){TmHttp(false,0,JSONObject(),e.message?:"Network unavailable")}
  finally{conn?.disconnect()}
 }
 fun signIn(email:String,password:String)=call("auth/v1/token?grant_type=password","POST",JSONObject().put("email",email).put("password",password))
 fun signUp(email:String,password:String)=call("auth/v1/signup","POST",JSONObject().put("email",email).put("password",password).put("data",JSONObject()))
 fun sync(device:String,token:String)=call("functions/v1/sync-device","POST",JSONObject().put("deviceId",device).put("appVersion","3.0.0"),token)
}

@Composable
fun NativeCloudPage(context:Context,executor:ExecutorService,onStatus:(String)->Unit) {
 var email by remember{mutableStateOf("")}
 var password by remember{mutableStateOf("")}
 var session by remember{mutableStateOf<JSONObject?>(null)}
 var busy by remember{mutableStateOf(false)}
 var message by remember{mutableStateOf("Sign in to sync your purchase. The keyboard and installed sounds work offline.")}
 var licence by remember{mutableStateOf(NativeLicenceManager.current(context))}
 val handler=remember{Handler(Looper.getMainLooper())}
 LaunchedEffect(Unit){session=TmSession.get(context)}
 LaunchedEffect(session) {
  val token=session?.optString("access_token").orEmpty()
  if(token.isNotBlank()) {
   executor.execute {
    val result=TmApi.sync(NativeLicenceManager.deviceId(context),token)
    handler.post {
     if(result.ok) {
      val code=result.json.optString("activationCode")
      if(code.isNotBlank()) {
       licence=NativeLicenceManager.activate(context,code)
       message=if(licence.active)"Purchase verified. ToneMaster automatically unlocked." else licence.message
       onStatus(if(licence.active)"TONEMASTER UNLOCKED" else "LICENCE CHECK FAILED")
      } else {
       licence=NativeLicenceManager.current(context)
       message=if(licence.active)"ToneMaster is unlocked on this device." else "Signed in. No completed purchase found yet."
      }
     } else message=result.error
    }
   }
  }
 }
 fun run(action:()->TmHttp,success:(TmHttp)->Unit){
  if(busy)return
  busy=true;message="Connecting securely…"
  executor.execute{val result=action();handler.post{busy=false;if(result.ok)success(result)else message=result.error}}
 }
 Column(Modifier.fillMaxSize().background(Color(0xFF070A10)).verticalScroll(rememberScrollState()).padding(14.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
  Text("TONEMASTER ACCOUNT",color=Color.White,fontSize=18.sp)
  Text("AUTOMATIC PURCHASE UNLOCK",color=Color(0xFF59C9FF),fontSize=10.sp)
  Text(message,color=Color(0xFFB8C5D8),fontSize=11.sp)
  if(session==null){
   OutlinedTextField(email,{email=it},label={Text("Email")},singleLine=true,modifier=Modifier.fillMaxWidth())
   OutlinedTextField(password,{password=it},label={Text("Password")},visualTransformation=PasswordVisualTransformation(),singleLine=true,modifier=Modifier.fillMaxWidth())
   Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
    Button(enabled=!busy&&email.contains("@")&&password.isNotBlank(),onClick={run({TmApi.signIn(email.trim(),password)}){r->TmSession.save(context,r.json);session=r.json;password="";message="Signed in. Sync your device to check your purchase.";onStatus("ACCOUNT SIGNED IN")}}){Text("SIGN IN")}
    OutlinedButton(enabled=!busy&&email.contains("@")&&password.length>=8,onClick={run({TmApi.signUp(email.trim(),password)}){r->
     if(r.json.has("access_token")){TmSession.save(context,r.json);session=r.json;message="Account created. Sync your device."}
     else message="Account created. Check your email for confirmation, then sign in."
     password=""
    }}){Text("REGISTER")}
   }
  }else{
   Text("SIGNED IN: "+session?.optJSONObject("user")?.optString("email",""),color=Color(0xFF65D6A5),fontSize=12.sp)
   Text("DEVICE ID: "+NativeLicenceManager.deviceId(context),color=Color.White,fontSize=12.sp)
   Button(enabled=!busy,onClick={
    val token=session?.optString("access_token").orEmpty()
    run({TmApi.sync(NativeLicenceManager.deviceId(context),token)}){r->
     val code=r.json.optString("activationCode")
     if(code.isNotBlank()){
      licence=NativeLicenceManager.activate(context,code)
      message=if(licence.active)"Purchase verified. ToneMaster is now unlocked on this device." else licence.message
     }else{
      val status=r.json.optString("licenseStatus","not_purchased")
      licence=NativeLicenceManager.current(context)
      message=when(status){"not_purchased"->"No completed purchase found for this account or Device ID yet.";"revoked","device_revoked"->"This device licence has been revoked. Contact support.";else->if(licence.active)"ToneMaster is unlocked." else "Device synced. $status"}
     }
     onStatus(if(licence.active)"TONEMASTER UNLOCKED" else "DEVICE SYNCED")
    }
   }){Text("SYNC AND UNLOCK")}
   OutlinedButton(enabled=!busy,onClick={TmSession.clear(context);session=null;message="Signed out. Offline audio remains available."}){Text("SIGN OUT")}
   AccountDeviceManager(context, executor, session?.optString("access_token").orEmpty())
  }
  Text(if(licence.active)"APP STATUS: UNLOCKED" else "APP STATUS: NOT YET UNLOCKED",color=if(licence.active)Color(0xFF65D6A5) else Color(0xFFFFC17D),fontSize=12.sp)
  Text("New PayPal purchases unlock automatically after payment confirmation. Previously purchased devices unlock after the owner verifies the Device ID. No customer licence key entry is needed.",color=Color(0xFF8EA3BA),fontSize=10.sp)
  if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
 }
}


@Composable
private fun AccountDeviceManager(context: Context, executor: ExecutorService, token: String) {
 var devices by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
 var loading by remember { mutableStateOf(false) }
 var status by remember { mutableStateOf("One account supports up to 3 active devices: for example your phone, tablet and PC.") }
 val handler = remember { Handler(Looper.getMainLooper()) }
 fun refresh() {
  if (loading || token.isBlank()) return
  loading = true
  executor.execute {
   val result = TmApi.call("functions/v1/manage-devices", token=token)
   handler.post {
    loading = false
    if (result.ok) {
     val array = result.json.optJSONArray("devices")
     devices = if (array == null) emptyList() else (0 until array.length()).mapNotNull { array.optJSONObject(it) }
     status = "Active devices: ${devices.count { it.isNull("revoked_at") }} of 3"
    } else status = result.error
   }
  }
 }
 LaunchedEffect(token) { refresh() }
 Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
  Text("YOUR DEVICES", color = Color.White, fontSize = 14.sp)
  Text(status, color = Color(0xFFB8C5D8), fontSize = 10.sp)
  OutlinedButton(enabled = !loading, onClick = { refresh() }) { Text(if (loading) "CHECKING…" else "REFRESH DEVICES") }
  devices.forEach { device ->
   val revoked = !device.isNull("revoked_at")
   val label = device.optString("device_label").ifBlank { device.optString("platform").uppercase() + " device" }
   Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
    Column(Modifier.weight(1f)) {
     Text(label, color = Color.White, fontSize = 11.sp)
     Text(device.optString("platform") + " • " + device.optString("device_code"), color = Color(0xFF8EA3BA), fontSize = 9.sp)
     Text(if (revoked) "DEACTIVATED" else "ACTIVE", color = if (revoked) Color(0xFF59C9FF) else Color(0xFF65D6A5), fontSize = 9.sp)
    }
    if (!revoked && device.optString("id").isNotBlank()) {
     TextButton(enabled = !loading, onClick = {
      loading = true
      val id = device.optString("id")
      executor.execute {
       val result = TmApi.call("functions/v1/manage-devices", method="POST",
        body=JSONObject().put("deviceId",id).put("reason","Customer removed device from account settings"),token=token)
       handler.post {
        loading = false
        status = if (result.ok) "Device deactivated. Refreshing device list…" else result.error
        if (result.ok) refresh()
       }
      }
     }) { Text("REMOVE", color = Color(0xFF59C9FF), fontSize = 10.sp) }
    }
   }
   Divider(color = Color(0xFF253247))
  }
 }
}
