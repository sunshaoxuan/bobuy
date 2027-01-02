export const labels={
 'zh-CN':{
  lost:'未查到回执，页面重载后未保留原请求。请先读取订单，核对后再编辑。',
  title:'调整未购商品',close:'关闭',add:'添加商品',allocated:'已分配',short:'缺货',pending:'待买',total:'总量',remove:'移除',undo:'撤销',
  reason:'修改原因',review:'核对变更',save:'确认修改',back:'返回编辑',required:'请填写修改原因',unchanged:'请先调整数量或添加商品。',
  range:'请检查数量，不能低于已分配及缺货合计，最多 99。',empty:'不能移除整单，请使用订单取消流程。',limit:'一次最多调整 50 行。',
  basis:'请重新选择有规格、单位和有效日元售价的商品。',protected:'已分配商品请返回编辑后逐件处理。',
  identify:'商品不明，请核对名称和规格',stockDenied:'请核对订单归属和逐件处理权限。',
  swap:'更换仅移出待买部分，请核对新品数量和单位。',conflict:'订单、分配或价格已变化，未保存。请重新读取后核对。',reload:'重新读取',
  failed:'读取失败，请重试。',blocked:'当前订单不可修改，请重新读取。',unknown:'提交结果待确认，请先查询原回执。',check:'查询回执',retry:'原号重试',
  missing:'暂未查到回执。请稍后再查，或用原操作号重试。',saved:'修改已保存',refresh:'已保存，列表未更新，请刷新。',forbidden:'当前账号无权操作，请检查登录状态。',invalid:'未保存，请核对商品、数量和原因。'
 },
 'zh-TW':{
  lost:'未查到回執，頁面重載後未保留原請求。請先讀取訂單，核對後再編輯。',
  title:'調整未購商品',close:'關閉',add:'新增商品',allocated:'已分配',short:'缺貨',pending:'待買',total:'總量',remove:'移除',undo:'復原',
  reason:'修改原因',review:'核對變更',save:'確認修改',back:'返回編輯',required:'請填寫修改原因',unchanged:'請先調整數量或新增商品。',
  range:'請檢查數量，不可低於已分配及缺貨合計，最多 99。',empty:'不能移除整單，請使用訂單取消流程。',limit:'一次最多調整 50 行。',
  basis:'請重新選擇有規格、單位及有效日圓售價的商品。',protected:'已分配商品請返回編輯後逐件處理。',
  identify:'商品不明，請核對名稱與規格',stockDenied:'請核對訂單歸屬與逐件處理權限。',
  swap:'更換僅移出待買部分，請核對新品數量和單位。',conflict:'訂單、分配或價格已變更，未儲存。請重新讀取後核對。',reload:'重新讀取',
  failed:'讀取失敗，請重試。',blocked:'目前訂單無法修改，請重新讀取。',unknown:'提交結果待確認，請先查詢原回執。',check:'查詢回執',retry:'原號重試',
  missing:'暫未查到回執。請稍後再查，或用原操作號重試。',saved:'修改已儲存',refresh:'已儲存，列表未更新，請重新整理。',forbidden:'目前帳號無權操作，請檢查登入狀態。',invalid:'未儲存，請核對商品、數量和原因。'
 },
 'ja-JP':{
  lost:'処理結果がなく、再読込前の入力は残っていません。注文を読み直してから編集してください。',
  title:'未購入分を変更',close:'閉じる',add:'商品を追加',allocated:'割当済み',short:'欠品',pending:'購入予定',total:'合計数',remove:'削除',undo:'元に戻す',
  reason:'変更理由',review:'変更を確認',save:'変更を確定',back:'編集に戻る',required:'変更理由を入力してください。',unchanged:'数量を変更するか商品を追加してください。',
  range:'割当済みと欠品の合計以上、99 以下で入力してください。',empty:'全商品を削除する場合は注文取消をご利用ください。',limit:'一度に変更できるのは 50 行までです。',
  basis:'規格、単位、円建ての価格がある商品を選択してください。',protected:'編集に戻り、割当済みの商品を個別に処理してください。',
  identify:'商品名と規格を確認してください',stockDenied:'注文の顧客と個別処理の権限を確認してください。',
  swap:'交換は未購入分のみです。新商品の数量と単位をご確認ください。',conflict:'注文、割当または価格が変更されました。未保存です。再読込してご確認ください。',reload:'再読込',
  failed:'読み込めません。再試行してください。',blocked:'現在変更できません。再読込してください。',unknown:'保存結果が不明です。処理結果をご確認ください。',check:'処理結果を確認',retry:'同じ番号で再試行',
  missing:'処理結果がありません。後で確認するか同じ番号で再試行してください。',saved:'変更を保存しました',refresh:'保存済みです。一覧を更新してください。',forbidden:'操作権限がありません。ログインをご確認ください。',invalid:'未保存です。商品、数量と理由をご確認ください。'
 },
 'en-US':{
  lost:'No receipt found. The original input was cleared on reload. Check the latest order before editing.',
  title:'Edit unpurchased items',close:'Close',add:'Add product',allocated:'Allocated',short:'Unavailable',pending:'To buy',total:'Total quantity',remove:'Remove',undo:'Undo',
  reason:'Reason for change',review:'Review changes',save:'Confirm changes',back:'Back to editing',required:'Enter a reason for this change.',unchanged:'Change a quantity or add a product.',
  range:'Keep the total between the allocated plus unavailable quantity and 99.',empty:'Use order cancellation to remove every item.',limit:'Change up to 50 lines at once.',
  basis:'Select a product with a size, unit and valid JPY price.',protected:'Return to editing to manage allocated units.',
  identify:'Unknown item. Check the name and size',stockDenied:'Check the order owner and your permission to manage units.',
  swap:'Only unpurchased units will be replaced. Check the new quantity and unit.',conflict:'Order, allocation or price changed. Nothing saved. Reload and review.',reload:'Reload',
  failed:'Could not load. Try again.',blocked:'This order cannot be edited now. Reload to check.',unknown:'Save status unknown. Check the original receipt first.',check:'Check receipt',retry:'Retry with same ID',
  missing:'No receipt yet. Check again later or retry with the same ID.',saved:'Changes saved',refresh:'Saved. Refresh the order list.',forbidden:'Access denied. Check your sign-in.',invalid:'Not saved. Check the product, quantity and reason.'
 }
};
