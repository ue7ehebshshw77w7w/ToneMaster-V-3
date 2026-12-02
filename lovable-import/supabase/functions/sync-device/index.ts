import { preflight, respond, safeError } from "../_shared/http.ts";
import { adminDb, requireUser } from "../_shared/supabase.ts";
const PUB="_1vgYHTvzTMJ0TAD5-djhTU97YJNDoe-TwqsNPXePuY";
const PREFIX=new Uint8Array([48,42,48,5,6,3,43,101,112,3,33,0]);
const dec=(s:string)=>Uint8Array.from(atob(s.replace(/-/g,"+").replace(/_/g,"/")+"=".repeat((4-s.length%4)%4)),c=>c.charCodeAt(0));
const enc=(b:Uint8Array)=>{let s="";for(const x of b)s+=String.fromCharCode(x);return btoa(s).replace(/\+/g,"-").replace(/\//g,"_").replace(/=+$/g,"");};
async function sign(device:string,customer:string){
 const raw=dec(Deno.env.get("TONEMASTER_ED25519_PRIVATE_KEY")??"");
 const key=await crypto.subtle.importKey("pkcs8",raw.slice().buffer as ArrayBuffer,{name:"Ed25519"},false,["sign"]);
 const payload=new TextEncoder().encode(JSON.stringify({product:"ToneMaster",device,customer}));
 const sig=new Uint8Array(await crypto.subtle.sign("Ed25519",key,payload.slice().buffer as ArrayBuffer));
 const pub=await crypto.subtle.importKey("spki",new Uint8Array([...PREFIX,...dec(PUB)]).buffer as ArrayBuffer,{name:"Ed25519"},false,["verify"]);
 if(!await crypto.subtle.verify("Ed25519",pub,sig.slice().buffer as ArrayBuffer,payload.slice().buffer as ArrayBuffer))throw new Error("Signing key does not match Android public key.");
 const code="TM1."+enc(payload)+"."+enc(sig);
 const hash=Array.from(new Uint8Array(await crypto.subtle.digest("SHA-256",new TextEncoder().encode(code)))).map(x=>x.toString(16).padStart(2,"0")).join("");
 return {code,hash,payload:{product:"ToneMaster",device,customer},signature:enc(sig)};
}
Deno.serve(async req=>{
 const opt=preflight(req);if(opt)return opt;
 try{
  if(req.method!=="POST")return safeError(null,"METHOD_NOT_ALLOWED",405,"Method not allowed.");
  const user=await requireUser(req), body=await req.json();
  const code=typeof body.deviceId==="string"?body.deviceId.trim().toUpperCase():"";
  const version=typeof body.appVersion==="string"?body.appVersion.slice(0,32):null;
  const platform=typeof body.platform==="string"?body.platform.toLowerCase():"android";
  const label=typeof body.deviceLabel==="string"?body.deviceLabel.slice(0,80):null;
  if(!/^TM-[A-Z0-9][A-Z0-9-]{4,70}$/.test(code))return safeError(null,"DEVICE_ID_INVALID",400,"Invalid ToneMaster Device ID.");
  if(!["android","windows","macos","linux","web"].includes(platform))return safeError(null,"DEVICE_PLATFORM_INVALID",400,"Unsupported device platform.");
  const {data:legacy,error:le}=await adminDb.from("tm_legacy_purchases").select("status,customer_name").eq("device_code",code).maybeSingle();
  if(le)return safeError(le,"LEGACY_LOOKUP_FAILED",500,"Previous purchase could not be checked.");
  if(legacy?.status==="revoked")return respond({registered:false,licenseStatus:"revoked"});
  const {data:productForLimit,error:productLimitError}=await adminDb.from("tm_products").select("max_devices").eq("code","TONEMASTER_V3").single();
  if(productLimitError)return safeError(productLimitError,"PRODUCT_LOOKUP_FAILED",500,"Your account product could not be checked.");
  const {data:device,error:de}=await adminDb.rpc("tm_register_device",{p_user_id:user.id,p_device_code:code,p_platform:platform,p_app_version:version,p_device_label:label,p_max_devices:productForLimit.max_devices??3});
  if(de||!device)return safeError(de,"DEVICE_REGISTER_FAILED",de?.message?.includes("DEVICE_LIMIT_REACHED")?409:400,de?.message?.includes("DEVICE_LIMIT_REACHED")?"Your account has reached its 3-device limit. Remove an old device from account settings first.":"This device could not be registered.");
  let {data:license,error:licErr}=await adminDb.from("tm_licenses").select("id,status,expires_at").eq("device_id",device.id).eq("status","active").order("created_at",{ascending:false}).limit(1).maybeSingle();
  if(licErr)return safeError(licErr,"LICENSE_LOOKUP_FAILED",500,"Licence status could not be checked.");
  let source=license?"existing":"none", paymentId:string|null=null;
  if(!license&&legacy?.status==="verified")source="legacy_admin_verified";
  if(!license&&!legacy){
   const pays=await adminDb.from("tm_payments").select("id,product_id,amount_minor,currency").eq("user_id",user.id).eq("status","completed").order("completed_at",{ascending:true}).limit(20);
   if(pays.error)return safeError(pays.error,"PAYMENT_LOOKUP_FAILED",500,"Purchases could not be checked.");
   for(const p of pays.data??[]){
    const pr=await adminDb.from("tm_products").select("code,price_minor,currency").eq("id",p.product_id).maybeSingle();
    if(pr.data?.code!=="TONEMASTER_V3"||p.amount_minor!==pr.data.price_minor||p.currency.trim()!==pr.data.currency.trim())continue;
    paymentId=p.id;source="completed_payment";break;
   }
  }
  let activationCode:string|null=null;
  if(source!=="none"){
   // Purchases belong to the account; each registered phone, tablet or PC gets its own signed device activation.
   const allPacks=await adminDb.from("tm_packs").select("id").eq("published",true);
   if(allPacks.error)return safeError(allPacks.error,"PACK_ENTITLEMENT_LOOKUP_FAILED",500,"Your sound library access could not be prepared.");
   const ownedPacks=await adminDb.from("tm_pack_entitlements").select("pack_id").eq("user_id",user.id);
   if(ownedPacks.error)return safeError(ownedPacks.error,"PACK_ENTITLEMENT_CHECK_FAILED",500,"Your sound library access could not be checked.");
   const ownedIds=new Set((ownedPacks.data??[]).map((item:any)=>item.pack_id));
   const missing=(allPacks.data??[]).filter((pack:any)=>!ownedIds.has(pack.id)).map((pack:any)=>({user_id:user.id,pack_id:pack.id,payment_id:paymentId}));
   if(missing.length){const granted=await adminDb.from("tm_pack_entitlements").insert(missing);if(granted.error && granted.error.code!=="23505")return safeError(granted.error,"PACK_ENTITLEMENT_GRANT_FAILED",500,"Your sound-library access could not be prepared.");}
   const prof=await adminDb.from("tm_profiles").select("display_name").eq("user_id",user.id).maybeSingle();
   const customer=(legacy?.customer_name||prof.data?.display_name||"ToneMaster customer").trim().slice(0,100);
   const signed=await sign(code,customer);
   const product=await adminDb.from("tm_products").select("id").eq("code","TONEMASTER_V3").single();
   if(license){
    const updated=await adminDb.from("tm_licenses").update({key_hash:signed.hash,signed_payload:signed.payload,signature_b64:signed.signature,updated_at:new Date().toISOString()}).eq("id",license.id);
    if(updated.error)return safeError(updated.error,"LICENCE_REFRESH_FAILED",500,"Your licence could not be refreshed.");
   }else{
    const created=await adminDb.from("tm_licenses").insert({user_id:user.id,device_id:device.id,product_id:product.data.id,payment_id:paymentId,status:"active",key_hash:signed.hash,signed_payload:signed.payload,signature_b64:signed.signature,issued_at:new Date().toISOString()}).select("id,status,expires_at").single();
    if(created.error||!created.data)return safeError(created.error,"AUTO_UNLOCK_FAILED",500,"Purchase verified but automatic unlocking failed. Contact support.");
    license=created.data;
   }
   activationCode=signed.code;
  }
  return respond({registered:true,device:{deviceId:device.device_code,platform:device.platform,appVersion:version,lastSeenAt:new Date().toISOString()},licenseStatus:license?.status??"not_purchased",licenseId:license?.id??null,expiresAt:license?.expires_at??null,entitlementSource:source,activationCode,autoUnlocked:!!activationCode,serverCheckedAt:new Date().toISOString()});
 }catch(e){return safeError(e,"DEVICE_SYNC_FAILED",400,"Device status could not be synchronised.");}
});