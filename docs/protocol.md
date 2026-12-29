# Заявки на пропуск TRASSIR СКУД: протокол

Источник: разбор TRASSIR Client 4.3.16 (Android) и скрипта страницы `/s/pacs/static/bundle.js`
с действующего сервера (25.12.2026). Чтение, создание и удаление заявок проверены вживую из Android-версии.

## Вход

`POST https://<сервер>:<порт>/login`, тело формы `password=...&username=...`.
Ответ: `{"success":1,"sid":"..."}` или `{"success":0,"error_code":"..."}`.
Порт по умолчанию 8080. Сертификат нужно закреплять по отпечатку при первом входе.
У учётной записи должен быть включён вход с мобильного/веб и связь с персоной в СКУД.

Для облачной учётной записи порядок другой, см. «Подключение».

## Запросы СКУД

Все: `POST https://<сервер>:<порт>/s/pacs/<метод>`, тело JSON, cookie `sid=<сессия>`.
Истёкшая сессия: код **200** и `{"error_code":"no session","success":0}` (проверено вживую). Устаревший ключ `/t/<XXXYYY>/`: код 403.
Ключ `/t/<XXXYYY>/` живёт, пока идут запросы: после ~25 с тишины любой запрос по нему даёт код 500 (проверено). Нужен новый `want-backend`; прежний `sid` через новый ключ работает. Перед созданием и удалением проверять соединение чтением, перед повтором сверять список.

| Метод | Тело | Ответ |
|---|---|---|
| `available-visitor-templates` | `{}` | массив шаблонов: `id`, `name`, `allowed_ids` (ключи `plate`, `card`) |
| `visitor-requests-list` | `{"timeout_s":20}` | `updated_items`: массив заявок |
| `visitor-request-add` | `{"visitors":[заявка],"language":"ru"}` | `{"visitors":[заявка]}` или `error_message`, `error_code` |
| `visitor-request-edit` | то же, с `guid` | то же |
| `visitor-request-remove` | `{"visitors":[заявка целиком]}` | `{"visitors":[заявка]}` |

`error_code` 11: страница показывает окно об ограничении демоверсии.

## Заявка

```json
{
  "name": "Иванов Иван",
  "comment": "Доставка документов",
  "pacs": {
    "visitor_template_id": 1,
    "visitor_request_status": "VRS_UNKNOWN",
    "visitor_ids": [{"type": "plate", "value": "A123BC77"}]
  }
}
```

В ответах дополнительно: `guid`, `created_ts`, `pacs.visitor_creator_name`, `pacs.access_levels`,
`can_edit`, `can_reject`, `can_issue`; у идентификаторов `exp_type`, `exp_details.minutes`.
Типы идентификаторов: `plate`, `card`, `qr_code`, `pincode`, `fingerprint`.

## Правила формы

- Шаблон обязателен (`id` не 0), имя обязательно, примечание до 300 знаков.
- Поле госномера показывается, только если в `allowed_ids` шаблона есть `plate`.
- Только `plate`: номер обязателен. `plate` и `card`: номер можно не указывать.
- Нет `plate`: `visitor_ids` пустой.
- Маски в номере: `?` — ровно один неизвестный знак, `*` — один или несколько ([руководство TRASSIR](https://www.dssl.ru/files/trassir/manual/ru/setup-lpr-lists.html), раздел о списках номеров).

## Статусы

`VRS_CREATED` создана, `VRS_APPROVED` одобрена, `VRS_REJECTED` отклонена, `VRS_ISSUED` пропуск выдан,
`VRS_ARCHIVED` в архиве, `VRS_ACTIVATION_ERROR` ошибка активации.

## Подключение через облако (проверено вживую 25.12.2026, чтение)

1. `POST https://ru.cloud.trassir.com/home-find`, JSON `{"user":логин}`: `homes[].node`.
2. `POST https://<node>/weblogin`, форма `login`, `password`: `sid`, `shares_shortcut{guest_key{d,r}, shares[{home_node, owner}]}`.
   Возможны `need_captcha`, `two_fa_required`; неверный пароль: `success` 0.
3. Сервер расшарен владельцем, поэтому вход на его узел: `POST https://<home_node>/weblogin`, форма
   `recaptcha=&client=Mobile Trassir Client for Android&guest_key=<JSON guest_key>&oauth_key=&login=<owner>&password=`: `sid` узла.
4. `POST https://<home_node>/get/?sid=`, JSON `{"category":"devices","fields":["device_name","device_id","device_guid","device_type"]}`: `records_selected[]`.
5. `GET https://<home_node>/want-backend?trassir_guid=<device_guid>&sid=`: `redirect`, `present_this_to_authorize`.
6. `POST https://<redirect>/want-backend`, тело `present_this_to_authorize`: `XXXYYY`.
7. `POST https://<redirect>/t/<XXXYYY>/login`, форма `password=CLOUDPLAINSID%20<sid узла владельца>&username=<свой логин>`: `sid` сервера.
   Пробел обязательно `%20`, с `+` сервер отвечает «invalid username or password». В ответе есть `offline_password`: не писать в журнал.
8. СКУД: `POST https://<redirect>/t/<XXXYYY>/s/pacs/<метод>`, cookie `sid=<sid сервера>`.

Все адреса с обычными сертификатами, все узлы в `*.trassir.com`. `want-backend-with-login` для расшаренного сервера даёт 502.
`visitor-requests-list` отвечает: `updated_items`, `deleted_item_ids`, `clear_before_update`, `modification_id`.
Шаблон также содержит `issue_required` и срок `allowed_ids.plate.exp_details.minutes`.

## Веб-версия (браузер)
Проверено вживую 25.12.2026 чтением (WebKit). Создание и удаление заявок из браузера вживую не проверялись.
- Все нужные ответы содержат `Access-Control-Allow-Origin: *`, запросы идут из браузера прямо в облако.
- `OPTIONS` для облачных методов даёт 404, поэтому тело отправляется как `text/plain` или форма, без своих заголовков.
- `sid` сервера передаётся в адресе (`/s/pacs/<метод>?sid=`), cookie не нужна.
- Ключ `XXXYYY` содержит `$ + =`. В путь его вставлять **как есть**: с `%24 %2B %3D` сервер отвечает 403 на `/login`.
- Локальная проверка: `node --test test/trassir.test.js`; `node test/serve.js` + `python test/ui.py <папка> webkit`.
- 26.12.2026, 1.4.1: повторный запуск давал пустой экран — `sw.js` ждал зависшую сеть. Теперь запуск из запаса, обновление в фоне. Перед каждой выкладкой: `node deploy/stamp.js` (новая метка, иначе телефоны не обновятся), затем тесты и `test/relaunch.py`; `sw.js` копировать последним.
