export const gmailPattern='[^\\s@]+@[gG][mM][aA][iI][lL]\\.[cC][oO][mM]';
export const gmailMessage='Email phải có đuôi @gmail.com.';
const gmailAddress=new RegExp('^(?:'+gmailPattern+')$');
export function isGmail(email){
 return email.length<=190&&gmailAddress.test(email);
}
