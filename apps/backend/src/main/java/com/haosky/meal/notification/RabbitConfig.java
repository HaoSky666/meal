package com.haosky.meal.notification;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;

@Configuration
public class RabbitConfig {
    public static final String EXCHANGE = "meal.events";
    public static final String ONLINE_QUEUE = "meal.online-notifications";
    @Bean TopicExchange mealExchange() { return new TopicExchange(EXCHANGE, true, false); }
    @Bean Queue onlineQueue() { return new Queue(ONLINE_QUEUE, true); }
    @Bean Binding onlineBinding(Queue onlineQueue, TopicExchange mealExchange) { return BindingBuilder.bind(onlineQueue).to(mealExchange).with("tenant.*"); }
    @Bean MessageConverter rabbitMessageConverter() { return new Jackson2JsonMessageConverter(); }
}
