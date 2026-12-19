package org.theleakycauldron.diagonalley;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.theleakycauldron.diagonalley.productservice.repositories.DiagonAlleyElasticProductRepository;

@SpringBootTest
class DiagonAlleyApplicationTests {

	// Creating the real repository connects to Elasticsearch, and sending needs a Kafka broker
	@MockitoBean
	private DiagonAlleyElasticProductRepository elasticProductRepository;

	@MockitoBean
	private KafkaTemplate<String, String> kafkaTemplate;

	@Test
	void contextLoads() {
	}

}
