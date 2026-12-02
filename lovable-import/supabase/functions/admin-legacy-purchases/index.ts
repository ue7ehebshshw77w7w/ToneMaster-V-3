import { preflight, respond, safeError } from "../_shared/http.ts";
import { adminDb, isAdmin, requireUser } from "../_shared/supabase.ts";
Deno.serve(async req=>{
 const opt=preflight(req);if(opt)return opt;
 try{
  const user=await requireUser(req);if(!(await isAdmin(user.id)))return safeError(null,"ADMIN_REQUIRED",403,"Administrator access required.");
  if(req.method==="GET"){const r=await adminDb.from("tm_legacy_purchases").select("id,device_code,customer_name,customer_email,notes,status,verified_at,revoked_at,created_at").order("created_at",{ascending:false}).limit(500);if(r.error)return safeError(r.error,"LIST_FAILED",500,"Could not load legacy purchase records.");return respond({purchases:r.data??[]});}
  if(req.method!=="POST")return safeError(null,"METHOD_NOT_ALLOWED",405,"Method not allowed.");
  const b=await req.json(),device=typeof b.deviceId==="string"?b.deviceId.trim().toUpperCase():"",action=b.action==="revoke"?"revoke":"verify";
  if(!/^TM(?:-[A-Z0-9]{4}){4}$/.test(device))return safeError(null,"DEVICE_ID_INVALID",400,"Enter a valid Device ID.");
  const old=await adminDb.from("tm_legacy_purchases").select("id").eq("device_code",device).maybeSingle();
  if(action==="revoke"){
   if(old.error||!old.data)return safeError(old.error,"NOT_FOUND",404,"Legacy purchase not found.");
   const r=await adminDb.from("tm_legacy_purchases").update({status:"revoked",revoked_at:new Date().toISOString(),updated_at:new Date().toISOString()}).eq("id",old.data.id);
   if(r.error)return safeError(r.error,"REVOKE_FAILED",500,"Could not revoke legacy verification.");
   await adminDb.from("tm_admin_audit").insert({actor_id:user.id,action:"legacy_purchase.revoke",target_table:"tm_legacy_purchases",target_id:old.data.id,details:{device_code:device,reason:b.reason??""}});
   return respond({revoked:true,deviceId:device});
  }
  const reason=typeof b.reason==="string"?b.reason.trim().slice(0,500):"";
  if(reason.length<5)return safeError(null,"REASON_REQUIRED",400,"Add a note explaining how the old purchase was verified.");
  const name=typeof b.customerName==="string"?b.customerName.trim().slice(0,120):"Previous customer";
  const email=typeof b.customerEmail==="string"?b.customerEmail.trim().slice(0,254).toLowerCase():null;
  if(email&&!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email))return safeError(null,"EMAIL_INVALID",400,"Enter a valid email or leave it blank.");
  const values={device_code:device,customer_name:name,customer_email:email,notes:reason,status:"verified",verified_by:user.id,verified_at:new Date().toISOString(),revoked_at:null,updated_at:new Date().toISOString()};
  const r=old.data?await adminDb.from("tm_legacy_purchases").update(values).eq("id",old.data.id).select("id,device_code,status").single():await adminDb.from("tm_legacy_purchases").insert(values).select("id,device_code,status").single();
  if(r.error||!r.data)return safeError(r.error,"VERIFY_FAILED",500,"Could not verify the previous purchase.");
  await adminDb.from("tm_admin_audit").insert({actor_id:user.id,action:"legacy_purchase.verify",target_table:"tm_legacy_purchases",target_id:r.data.id,details:{device_code:device,customer_email:email,reason}});
  return respond({verified:true,purchase:r.data,message:"Previous purchase verified. The app unlocks on its next signed-in sync."});
 }catch(e){return safeError(e,"LEGACY_ADMIN_FAILED",400,"Legacy purchase action failed.");}
});