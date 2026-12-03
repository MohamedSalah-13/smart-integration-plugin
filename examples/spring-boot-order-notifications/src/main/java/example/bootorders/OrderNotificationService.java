package example.bootorders;

import com.smart.integration.SmartIntegrationClient;
import com.smart.integration.ai.AIServiceException;
import com.smart.integration.whatsapp.WhatsAppSender.SendResult;
import org.springframework.stereotype.Service;

@Service
public class OrderNotificationService {
    private final SmartIntegrationClient client;

    public OrderNotificationService(SmartIntegrationClient client) {
        this.client = client;
    }

    public SendResult notifyOrderReady(String orderId, String phoneNumber) throws AIServiceException {
        String notification = client.askAI(orderId, "Order " + orderId + " is ready for pickup.");
        return client.sendWhatsAppMessage(phoneNumber, notification);
    }
}
