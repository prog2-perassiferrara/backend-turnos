# SPEC: Obtener y renovar el acceso técnico

**Estado:** Aprobada
**Revisión:** 2026-12-01.
**Referencias:** issue [#31](https://github.com/prog2-perassiferrara/backend-turnos/issues/31), [CU-03](../../use-cases/CU-03-consultar-disponibilidad.md), [CU-04](../../use-cases/CU-04-iniciar-reserva.md).
**Reemplaza, en lo que difiera:** [integracion-tecnica](../integracion-tecnica/SPEC.md), [simplificacion-reservas](../simplificacion-reservas/SPEC.md), [openapi-swagger](../openapi-swagger/SPEC.md).

## Qué construimos y para quién

Turnos obtiene de Catálogo el JWT técnico con el que consulta y opera en cátedra, lo reutiliza mientras sirve y lo renueva cuando hace falta. Beneficia a los usuarios que consultan disponibilidad o reservan: una falla transitoria no exige reiniciar el servicio.

## Situación actual

- El acceso se adquiere al arrancar, con ciclos de reintento y readquisición en segundo plano. Un fallo clasificado como permanente exige reiniciar Turnos.
- Turnos consulta además la configuración de cátedra, que Catálogo ya comprueba antes de entregar el JWT.
- Se conserva la cuenta técnica compartida, el endpoint protegido de Catálogo y la separación entre JWT de usuario, de servicio y técnico.

## Dentro del alcance

- **RF-01:** Obtener el JWT técnico de Catálogo con un JWT de servicio y reutilizarlo. Los pedidos simultáneos producen una sola obtención.
- **RF-02:** Seguir operando con cátedra con un JWT vigente aunque Catálogo esté detenido.
- **RF-03:** Descartar un JWT vencido o rechazado por cátedra y obtener otro en el siguiente pedido, sin repetir la operación rechazada.
- **RF-04:** Informar indisponibilidad si Catálogo no responde, rechaza o entrega una respuesta inválida, y volver a intentarlo en el próximo pedido sin reiniciar.
- **RF-05:** No exponer el JWT en errores, logs ni representaciones de texto.

## Fuera de alcance

- La sesión que Catálogo mantiene con cátedra.
- Rutas, cuerpos y códigos HTTP de las APIs propias.
- Que Catálogo invalide su sesión cuando cátedra rechaza el JWT en una llamada de Turnos.

## Flujo del caso de uso

1. Una operación necesita hablar con cátedra, o el servicio arranca.
2. Si Turnos tiene un JWT vigente, lo usa.
3. Si no lo tiene, lo pide a Catálogo identificándose con un JWT de servicio y lo conserva.
4. Si cátedra lo rechaza, Turnos lo descarta e informa indisponibilidad. La operación siguiente empieza por el paso 3.

## Datos y reglas de negocio

- El JWT técnico es de la cuenta de integración, común a ambos servicios. Nunca se entrega a KMP.
- La firma del JWT técnico la valida cátedra. Turnos lee solo su vencimiento.
- Un JWT sin vencimiento informado se usa hasta que cátedra lo rechace.
- Solo se descarta el JWT rechazado: si otro pedido ya lo renovó, el nuevo se conserva.

## Comportamiento del backend y casos alternativos

| Situación | Comportamiento esperado |
| --- | --- |
| Obtención en curso | Los demás pedidos esperan ese resultado, sin otra consulta. |
| Catálogo detenido, con JWT vigente | Se opera con cátedra normalmente. |
| Catálogo detenido, sin JWT | 503 en lo que requiere cátedra. Las reservas propias se siguen consultando. |
| Catálogo rechaza o responde algo ilegible | Indisponibilidad. El próximo pedido vuelve a intentar. |
| JWT vencido | Se reemplaza antes de usarlo. |
| Cátedra responde 401 | Se descarta ese JWT, sin repetir la operación. |
| Reinicio | El JWT se pide otra vez. El arranque no depende de conseguirlo. |

## Restricciones del pedido

- Usar la misma cuenta técnica y el mismo JWT que Catálogo, según el anexo de integración, sección 2.
- No cambiar los contratos HTTP propios ni el endpoint interno de Catálogo.
- Esperas acotadas y sin reintentos ilimitados.

## Criterios de aceptación

- **CA-01 · RF-01:** Dado que no hay JWT, cuando ocho pedidos lo necesitan a la vez, entonces Catálogo recibe una sola consulta, con JWT de servicio válido, y todos obtienen el mismo.
- **CA-02 · RF-02:** Dado un JWT vigente, cuando Catálogo no está disponible, entonces las operaciones con cátedra continúan.
- **CA-03 · RF-03:** Dado un JWT vencido o rechazado, cuando llega el siguiente pedido, entonces se obtiene otro. Rechazar uno anterior no descarta el vigente.
- **CA-04 · RF-04:** Dado un fallo de Catálogo, cuando vuelve a responder, entonces el siguiente pedido obtiene el JWT sin reiniciar.
- **CA-05 · RF-05:** Dado cualquier fallo, cuando se informa, entonces el mensaje no contiene el JWT ni el cuerpo recibido.

## Cómo se comprueba el comportamiento

| Criterio | Condiciones y pasos | Resultado esperado |
| --- | --- | --- |
| CA-01 | Ocho pedidos simultáneos con una obtención lenta. | Una consulta y el mismo JWT para todos. |
| CA-02 | Obtener el JWT, hacer fallar a Catálogo y pedirlo otra vez. | El mismo JWT, sin error. |
| CA-03 | Adelantar el reloj. Rechazar el JWT vigente y, aparte, uno anterior. | Se renueva en los dos primeros casos y se conserva en el último. |
| CA-04 | Responder 302, 401, 403, 500, 503 y cuerpos ilegibles, y después normalizar. | Error en cada caso y obtención correcta al normalizar. |
| CA-05 | Inspeccionar los errores anteriores. | Sin JWT, cuerpo ni causa encadenada. |

## Decisiones pendientes

Ninguna.
