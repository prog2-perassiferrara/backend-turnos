# SPEC: Ciclo del proceso de reserva

**Estado:** Aprobada
**Revisión:** 2026-12-01.
**Referencias:** issue [#31](https://github.com/prog2-perassiferrara/backend-turnos/issues/31), [CU-04](../../use-cases/CU-04-iniciar-reserva.md), [CU-05](../../use-cases/CU-05-completar-informacion.md), [CU-06](../../use-cases/CU-06-consultar-proceso.md), [CU-07](../../use-cases/CU-07-consultar-reservas.md), [CU-08](../../use-cases/CU-08-cancelar-reserva.md), [CU-09](../../use-cases/CU-09-recuperar-procesos.md).
**Reemplaza, en lo que difiera:** [inicio-reserva](../inicio-reserva/SPEC.md), [telefono-progreso-reserva](../telefono-progreso-reserva/SPEC.md), [cancelacion-abandono](../cancelacion-abandono/SPEC.md), [recuperacion-procesos](../recuperacion-procesos/SPEC.md), [simplificacion-reservas](../simplificacion-reservas/SPEC.md), [consolidar-avance-reserva](../consolidar-avance-reserva/SPEC.md).

## Qué construimos y para quién

El recorrido completo de una reserva, desde que el usuario elige un horario hasta que se confirma, vence, falla o se cancela. Se reducen los mecanismos superpuestos de concurrencia, reintento y recuperación, sin perder garantías para el usuario.

## Situación actual

- El inicio, el teléfono, la cancelación y la recuperación usan mecanismos propios de permiso, ciclos e intentos que se superponen.
- Se conservan las rutas y los cuerpos HTTP, la propiedad por usuario, la idempotencia por UUID y los contratos con cátedra.

## Dentro del alcance

- **RF-01:** Guardar la intención antes del hold. Repetir el mismo UUID y selección devuelve lo guardado sin otro POST. Hay un solo proceso pendiente por usuario.
- **RF-02:** Tratar como incierta una respuesta perdida. La del hold cierra el intento, y la de la confirmación lo deja en `HELD` para que lo resuelvan Kafka o REST. Ninguno de los dos POST se repite.
- **RF-03:** Guardar juntos el teléfono y el avance del proceso, y publicarlo con el mismo `eventId` hasta recibir el ACK o vencer el plazo. Un rechazo permite otro envío.
- **RF-04:** Confirmar juntos el evento y su efecto. Los repetidos no tienen efecto y uno tardío no reabre un cierre.
- **RF-05:** Cancelar solo reservas propias confirmadas. Repetir la cancelación es seguro.
- **RF-06:** Revisar periódicamente los pendientes sin avance consultando a cátedra, y cerrar como `EXPIRED` los vencidos sin otro resultado. Si cátedra no responde, no se cierra.

## Fuera de alcance

- Disponibilidad, usuarios, seguridad y acceso técnico.
- Catálogo y Android.
- Recuperar reservas sin asociación local.

## Flujo del caso de uso

1. El usuario envía profesional, fecha, hora y un UUID propio.
2. Turnos comprueba que no tenga otro pendiente y que el horario siga libre, y guarda la intención.
3. Crea el hold, guarda sus identificadores y lo confirma inicialmente.
4. Llega el pedido de teléfono por Kafka y el usuario lo envía.
5. Turnos guarda el teléfono y lo publica en el topic asignado.
6. Llega el resultado: confirmación, rechazo del teléfono, vencimiento o proceso inválido. Un rechazo vuelve al paso 4 mientras haya plazo.
7. El usuario consulta su reserva y puede cancelarla si está confirmada.

## Datos y reglas de negocio

- El UUID del pedido identifica el proceso local. Los identificadores de cátedra no se exponen.
- El paciente y los nombres provienen de la cuenta autenticada, nunca del pedido.
- El teléfono se acepta solo si cátedra lo pidió y antes de `expiresAt`.
- Un evento se aplica si coinciden proceso, hold y solicitud, y la selección cuando la informa.
- Un estado final no retrocede, salvo una reserva confirmada que se cancela.
- El vencimiento local se aplica un minuto después de `expiresAt`, para recibir resultados en camino.

## Comportamiento del backend y casos alternativos

| Situación | Comportamiento esperado |
| --- | --- |
| Operación en curso | El mismo UUID devuelve el proceso guardado. Otro UUID recibe 409 con el pendiente. |
| Sin reservas | Historial vacío, sin error. |
| Entrada inválida o referencia inexistente | 400 o 404, sin llamar a cátedra si se detecta antes. |
| Proceso ajeno | 404, igual que uno inexistente. |
| Respuesta del hold perdida | `FAILED`. El usuario consulta de nuevo la disponibilidad. |
| Respuesta de la confirmación perdida | `HELD`, hasta que Kafka o REST informen. |
| Teléfono rechazado | Vuelve a pedirse, antes del plazo. |
| Kafka no disponible | El teléfono queda guardado y se publica después. |
| Evento repetido o fuera de orden | Sin efecto si ya se procesó o contradice un cierre. |
| Evento perdido | Lo resuelve la revisión periódica, salvo el pedido de teléfono, que termina venciendo. |
| Catálogo no disponible | No se inician reservas. Las propias se consultan. |
| Reinicio con pendientes | Se retoman sin intervención del usuario. |
| Dos escrituras simultáneas | Se conserva una y la otra se resuelve contra el estado guardado. |

## Restricciones del pedido

- No cambiar rutas, cuerpos ni nombres de campos HTTP.
- No repetir un POST cuyo resultado se desconoce, según el anexo de integración, sección 18.4.
- No borrar datos existentes.

## Criterios de aceptación

- **CA-01 · RF-01:** Dado un inicio, cuando se repite con el mismo UUID y selección, entonces devuelve el mismo proceso con un solo hold. Con dos inicios simultáneos del mismo usuario se crea un solo hold.
- **CA-02 · RF-02:** Dada una respuesta perdida, cuando es del hold, entonces el intento se cierra y, cuando es de la confirmación, queda en `HELD`. En ningún caso se repite el POST.
- **CA-03 · RF-03:** Dado un pedido de teléfono, cuando el usuario responde, entonces respuesta y avance quedan guardados juntos o ninguno, y un rechazo permite corregirla.
- **CA-04 · RF-04:** Dado un evento, cuando se repite, llega tarde o no se puede guardar, entonces no duplica efectos, no reabre un cierre y en el último caso se entrega otra vez.
- **CA-05 · RF-05:** Dada una reserva, cuando se cancela, entonces solo lo logra su dueño y si está confirmada. Repetirlo no cambia el resultado.
- **CA-06 · RF-06:** Dado un pendiente sin avance, cuando cátedra informa su estado, entonces se aplica. Si venció sin otro resultado queda `EXPIRED` y si cátedra no responde no cambia.

## Cómo se comprueba el comportamiento

| Criterio | Condiciones y pasos | Resultado esperado |
| --- | --- | --- |
| CA-01 | Repetir el inicio y lanzar varios a la vez. | Un proceso y un hold. |
| CA-02 | Cortar la respuesta de cada POST. | Cierre o `HELD`, sin repetición. |
| CA-03 | Impedir que el proceso avance. Rechazar el teléfono y enviar otro. | Nada guardado a medias. Dos publicaciones con distinto `eventId`. |
| CA-04 | Repetir un evento, enviarlo después del cierre e impedir que se registre. | Un efecto, cierre conservado y nueva entrega. |
| CA-05 | Cancelar propia, ajena, pendiente y con respuesta perdida. | Solo la propia confirmada, y sin duplicar al repetir. |
| CA-06 | Dejar pendientes quietos o vencidos, con y sin respuesta de cátedra. | Reconciliado, `EXPIRED` o sin cambios. |

## Decisiones pendientes

Ninguna.
