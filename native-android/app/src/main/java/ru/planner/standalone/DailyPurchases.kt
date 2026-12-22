package ru.planner.standalone

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun PurchaseQuickEntry(key:String, add:suspend (List<Ingredient>)->Unit) {
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var name by rememberSaveable(key){mutableStateOf("")}
    var quantity by rememberSaveable(key){mutableStateOf("1")}
    var unit by rememberSaveable(key){mutableStateOf("шт.")}
    var voiceText by rememberSaveable(key){mutableStateOf("")}
    var voiceOpen by rememberSaveable(key){mutableStateOf(false)}
    var busy by remember{mutableStateOf(false)}
    var error by rememberSaveable(key){mutableStateOf("")}
    fun submit(items:List<Ingredient>, voice:Boolean=false) {
        if(busy||items.isEmpty())return
        busy=true;error=""
        scope.launch {
            try {
                add(items)
                if(voice){voiceOpen=false;voiceText=""} else {name="";quantity="1";unit="шт."}
                ReminderWorker.refresh(context)
            } catch(e:CancellationException){throw e}
            catch(e:Exception){error="Не удалось добавить покупку."}
            finally{busy=false}
        }
    }
    Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
        Text("Добавить продукты",style=MaterialTheme.typography.titleMedium)
        OutlinedTextField(name,{name=it},enabled=!busy,singleLine=true,
            label={Text("Что купить?")},modifier=Modifier.fillMaxWidth(),
            trailingIcon={Box(Modifier.testTag("shopping-product-mic")){VoiceInput{voiceText=it;voiceOpen=true}}})
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp),verticalAlignment=Alignment.CenterVertically){
            TextButton(modifier=Modifier.width(36.dp),onClick={quantity=((quantity.toIntOrNull()?:1)-1).coerceAtLeast(1).toString()},contentPadding=PaddingValues(0.dp)){Text("−")}
            OutlinedTextField(quantity,{quantity=it},label={Text("Кол-во")},singleLine=true,modifier=Modifier.weight(1f),enabled=!busy)
            TextButton(modifier=Modifier.width(36.dp),onClick={quantity=((quantity.toIntOrNull()?:0)+1).toString()},contentPadding=PaddingValues(0.dp)){Text("+")}
            OutlinedTextField(unit,{unit=it},label={Text("Ед.")},singleLine=true,modifier=Modifier.weight(1f),enabled=!busy)
            Button(modifier=Modifier.testTag("purchase-inline-add"),onClick={submit(listOf(Ingredient(name.trim(),quantity.trim(),unit.trim())))},enabled=!busy&&name.isNotBlank(),contentPadding=PaddingValues(horizontal=12.dp)){Text("+")}
        }
        if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
    }
    if(voiceOpen)AlertDialog(onDismissRequest={if(!busy)voiceOpen=false},title={Text("Проверить покупки")},
        text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)){
            OutlinedTextField(voiceText,{voiceText=it},enabled=!busy,label={Text("Продиктованные продукты")})
            VoiceProducts.parse(voiceText).forEach{item->Text(listOf(item.title,item.quantity,item.unit).filter{it.isNotBlank()}.joinToString(" "))}
            if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
        }},confirmButton={TextButton(enabled=!busy&&VoiceProducts.parse(voiceText).isNotEmpty(),onClick={submit(VoiceProducts.parse(voiceText),true)}){Text("Добавить")}},
        dismissButton={TextButton(enabled=!busy,onClick={voiceOpen=false}){Text("Отмена")}})
}

@Composable
internal fun DailyPlanPurchases(dao:ShoppingDao,day:String) {
    val entries by remember(day,dao){dao.itemsForDay(day)}.collectAsStateWithLifecycle(emptyList())
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var adding by rememberSaveable(day){mutableStateOf(false)}
    var editing by remember(day){mutableStateOf<ShoppingItem?>(null)}
    var error by remember{mutableStateOf("")}
    PlannerCard {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            Text("Покупки (${entries.size})",style=MaterialTheme.typography.titleMedium,modifier=Modifier.weight(1f))
            TextButton(modifier=Modifier.testTag("day-purchase-add"),onClick={adding=!adding}){Text(if(adding)"−" else "+")}
        }
        if(adding)PurchaseQuickEntry(day){dao.addDailyProducts(day,it)}
        if(entries.isEmpty()&&!adding)Text("Нет покупок",color=MaterialTheme.colorScheme.onSurfaceVariant)
        entries.sortedBy{it.bought}.forEach{item->
            key(item.id){ShoppingProductCard(item,false,{
                scope.launch{try{dao.setBought(item.id,!item.bought);ReminderWorker.refresh(context);error=""}catch(e:CancellationException){throw e}catch(e:Exception){error="Не удалось изменить покупку."}}
            },{editing=item})}
        }
        if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
    }
    editing?.let{item->
        var title by rememberSaveable(item.id){mutableStateOf(item.title)}
        var quantity by rememberSaveable(item.id){mutableStateOf(item.quantity)}
        var unit by rememberSaveable(item.id){mutableStateOf(item.unit)}
        var busy by remember{mutableStateOf(false)}
        AlertDialog(onDismissRequest={if(!busy)editing=null},title={Text("Изменить покупку")},
            text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
                OutlinedTextField(title,{title=it},enabled=!busy,label={Text("Продукт")})
                OutlinedTextField(quantity,{quantity=it},enabled=!busy,label={Text("Количество")})
                OutlinedTextField(unit,{unit=it},enabled=!busy,label={Text("Единица измерения")})
                if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
            }},confirmButton={TextButton(enabled=!busy&&title.isNotBlank(),onClick={
                busy=true
                scope.launch {
                    try { dao.findItem(item.id)?.let{dao.updateItem(it.copy(title=title.trim(),quantity=quantity.trim(),unit=unit.trim()))};ReminderWorker.refresh(context);editing=null;error="" }
                    catch(e:CancellationException){throw e}
                    catch(e:Exception){error="Не удалось сохранить покупку."}
                    finally{busy=false}
                }
            }){Text("Сохранить")}},dismissButton={TextButton(enabled=!busy,onClick={editing=null}){Text("Отмена")}})
    }
}
